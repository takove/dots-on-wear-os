"""Core Audio metadata for verification of the selected microphone route."""

import ctypes as C
import json
import os
import plistlib
import sys
import time
import uuid


def fourcc(text):
    if len(text) != 4:
        raise ValueError("A selector has exactly four characters")
    return int.from_bytes(text.encode("ascii"), "big")


def checked_pids(values):
    values = list(values)
    if not values or any(
        not isinstance(pid, int) or isinstance(pid, bool) or not 0 < pid <= 2147483647
        for pid in values
    ):
        raise ValueError("One or more explicit positive process IDs are required")
    return list(dict.fromkeys(values))


def aggregate_description(tap_uid, public, output_clock_uid=None):
    description = {
        "name": "Dot Watch Mic" if public else "Dot Watch Reply Capture",
        "uid": "local.dot-watch." + str(uuid.uuid4()),
        "private": 0 if public else 1,
        "taps": [{"uid": tap_uid, "drift": 1}],
    }
    # AudioHardware.h requires a private aggregate for tapautostart.
    if not public:
        description["tapautostart"] = 1
    if output_clock_uid:
        description["master"] = output_clock_uid
        description["subdevices"] = [{"uid": output_clock_uid}]
    return description


def output_clock_uid(native, device_id):
    """Only an explicitly selected, current, output-only default can clock a tap."""
    if device_id <= 0 or device_id != native.uint(1, "dOut"):
        raise ValueError("Clock ID must match the current default output device")
    if native.object_ids(device_id, "stm#", "inpt"):
        raise ValueError("Clock device has hardware input streams; refusing to add it")
    if not native.object_ids(device_id, "stm#", "outp"):
        raise ValueError("Clock device has no output streams")
    uid = native.string(device_id, "uid ")
    if not uid:
        raise ValueError("Clock device has no UID")
    return uid


class Address(C.Structure):
    _fields_ = [("selector", C.c_uint32), ("scope", C.c_uint32), ("element", C.c_uint32)]


class ASBD(C.Structure):
    _fields_ = [
        ("sample_rate", C.c_double),
        ("format_id", C.c_uint32),
        ("format_flags", C.c_uint32),
        ("bytes_per_packet", C.c_uint32),
        ("frames_per_packet", C.c_uint32),
        ("bytes_per_frame", C.c_uint32),
        ("channels_per_frame", C.c_uint32),
        ("bits_per_channel", C.c_uint32),
        ("reserved", C.c_uint32),
    ]


class AudioBuffer(C.Structure):
    _fields_ = [("channels", C.c_uint32), ("byte_size", C.c_uint32), ("data", C.c_void_p)]


class OneBufferList(C.Structure):
    _fields_ = [("count", C.c_uint32), ("buffers", AudioBuffer * 1)]


IOPROC = C.CFUNCTYPE(
    C.c_int32, C.c_uint32, C.c_void_p, C.c_void_p, C.c_void_p, C.c_void_p, C.c_void_p, C.c_void_p
)


def check(status, operation):
    if status:
        code = (status & 0xFFFFFFFF).to_bytes(4, "big")
        label = code.decode("ascii", errors="replace")
        raise RuntimeError(f"{operation}: OSStatus {status} ({label!r})")


def trace(operation, **values):
    print(
        json.dumps(
            {
                "native_step": operation,
                "pid": os.getpid(),
                "monotonic": round(time.monotonic(), 3),
                **values,
            }
        ),
        file=sys.stderr,
        flush=True,
    )


def wait_public_lifetime(seconds, stop, run_loop=None):
    """Keep the owner alive, optionally servicing its main-loop notifications."""
    deadline = time.monotonic() + seconds
    while not stop[0] and time.monotonic() < deadline:
        duration = min(0.1, deadline - time.monotonic())
        if duration <= 0:
            break
        started = time.monotonic()
        if run_loop is not None:
            run_loop(duration)
        # CFRunLoopRunInMode can return immediately when no source is attached.
        # Avoid spinning while retaining the existing short cancellation bound.
        remaining = duration - (time.monotonic() - started)
        if not stop[0] and remaining > 0:
            time.sleep(remaining)


class Native:
    def __init__(self):
        if sys.platform != "darwin":
            raise RuntimeError("This prototype requires macOS 14.2 or newer")
        self.ca = C.CDLL("/System/Library/Frameworks/CoreAudio.framework/CoreAudio")
        self.cf = C.CDLL("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
        self.foundation = C.CDLL("/System/Library/Frameworks/Foundation.framework/Foundation")
        self.objc = C.CDLL("/usr/lib/libobjc.A.dylib")
        self.objc.objc_getClass.argtypes = [C.c_char_p]
        self.objc.objc_getClass.restype = C.c_void_p
        self.objc.sel_registerName.argtypes = [C.c_char_p]
        self.objc.sel_registerName.restype = C.c_void_p
        self.bind(
            self.ca,
            "AudioObjectGetPropertyDataSize",
            C.c_int32,
            C.c_uint32,
            C.POINTER(Address),
            C.c_uint32,
            C.c_void_p,
            C.POINTER(C.c_uint32),
        )
        self.bind(
            self.ca,
            "AudioObjectGetPropertyData",
            C.c_int32,
            C.c_uint32,
            C.POINTER(Address),
            C.c_uint32,
            C.c_void_p,
            C.POINTER(C.c_uint32),
            C.c_void_p,
        )
        self.bind(self.cf, "CFRelease", None, C.c_void_p)
        self.bind(self.cf, "CFDataCreate", C.c_void_p, C.c_void_p, C.c_void_p, C.c_long)
        self.bind(
            self.cf,
            "CFPropertyListCreateWithData",
            C.c_void_p,
            C.c_void_p,
            C.c_void_p,
            C.c_ulong,
            C.c_void_p,
            C.POINTER(C.c_void_p),
        )
        self.bind(self.cf, "CFStringGetLength", C.c_long, C.c_void_p)
        self.bind(self.cf, "CFStringGetMaximumSizeForEncoding", C.c_long, C.c_long, C.c_uint32)
        self.bind(
            self.cf, "CFStringGetCString", C.c_bool, C.c_void_p, C.c_void_p, C.c_long, C.c_uint32
        )
        for name in ["AudioHardwareCreateProcessTap", "AudioHardwareCreateAggregateDevice"]:
            if not hasattr(self.ca, name):
                raise RuntimeError("Core Audio taps require macOS 14.2 or newer")
            self.bind(self.ca, name, C.c_int32, C.c_void_p, C.POINTER(C.c_uint32))
        for name in ["AudioHardwareDestroyProcessTap", "AudioHardwareDestroyAggregateDevice"]:
            self.bind(self.ca, name, C.c_int32, C.c_uint32)
        self.bind(
            self.ca,
            "AudioDeviceCreateIOProcID",
            C.c_int32,
            C.c_uint32,
            IOPROC,
            C.c_void_p,
            C.POINTER(C.c_void_p),
        )
        for name in ["AudioDeviceDestroyIOProcID", "AudioDeviceStart", "AudioDeviceStop"]:
            self.bind(self.ca, name, C.c_int32, C.c_uint32, C.c_void_p)

    @staticmethod
    def bind(lib, name, returns, *arguments):
        fn = getattr(lib, name)
        fn.restype, fn.argtypes = returns, list(arguments)

    def msg(self, obj, selector, returns=C.c_void_p, argtypes=(), args=()):
        fn = C.CFUNCTYPE(returns, C.c_void_p, C.c_void_p, *argtypes)(("objc_msgSend", self.objc))
        return fn(obj, self.objc.sel_registerName(selector.encode()), *args)

    def run_loop_pump(self):
        # AudioHardwareDeprecated.h documents the main CFRunLoop as the HAL's
        # default notification loop. This opt-in diagnostic changes no routing.
        self.bind(self.cf, "CFRunLoopRunInMode", C.c_int32, C.c_void_p, C.c_double, C.c_ubyte)
        mode = C.c_void_p.in_dll(self.cf, "kCFRunLoopDefaultMode")
        return lambda seconds: self.cf.CFRunLoopRunInMode(mode, seconds, True)

    def property_bytes(self, obj, selector, scope="glob", qualifier=None):
        address = Address(fourcc(selector), fourcc(scope), 0)
        size = C.c_uint32()
        qlen = C.sizeof(qualifier) if qualifier is not None else 0
        qptr = C.byref(qualifier) if qualifier is not None else None
        check(
            self.ca.AudioObjectGetPropertyDataSize(
                obj, C.byref(address), qlen, qptr, C.byref(size)
            ),
            f"read size {selector} for {obj}",
        )
        if size.value > 8 * 1024 * 1024:
            raise RuntimeError("Unexpected Core Audio property size")
        buffer = C.create_string_buffer(size.value)
        check(
            self.ca.AudioObjectGetPropertyData(
                obj, C.byref(address), qlen, qptr, C.byref(size), buffer
            ),
            f"read {selector} for {obj}",
        )
        return buffer.raw[: size.value]

    def uint(self, obj, selector, scope="glob", qualifier=None):
        raw = self.property_bytes(obj, selector, scope, qualifier)
        if len(raw) != 4:
            raise RuntimeError("Expected UInt32 property")
        return int.from_bytes(raw, sys.byteorder)

    def object_ids(self, obj, selector, scope="glob"):
        raw = self.property_bytes(obj, selector, scope)
        if len(raw) % 4:
            raise RuntimeError("Invalid AudioObjectID array")
        return list((C.c_uint32 * (len(raw) // 4)).from_buffer_copy(raw))

    def string(self, obj, selector):
        raw = self.property_bytes(obj, selector)
        if len(raw) != C.sizeof(C.c_void_p):
            raise RuntimeError("Expected CFString reference")
        pointer = C.c_void_p.from_buffer_copy(raw)
        if not pointer.value:
            return ""
        try:
            length = self.cf.CFStringGetLength(pointer)
            size = self.cf.CFStringGetMaximumSizeForEncoding(length, 0x08000100) + 1
            buffer = C.create_string_buffer(size)
            if not self.cf.CFStringGetCString(pointer, buffer, size, 0x08000100):
                raise RuntimeError("Cannot decode Core Audio string")
            return buffer.value.decode("utf-8")
        finally:
            self.cf.CFRelease(pointer)

    def cf_value(self, value):
        raw = plistlib.dumps(value, fmt=plistlib.FMT_XML)
        buffer = C.create_string_buffer(raw)
        data = self.cf.CFDataCreate(None, buffer, len(raw))
        if not data:
            raise MemoryError("CFDataCreate failed")
        error = C.c_void_p()
        try:
            result = self.cf.CFPropertyListCreateWithData(None, data, 0, None, C.byref(error))
            if not result:
                raise RuntimeError("Cannot build Core Foundation property list")
            return result
        finally:
            self.cf.CFRelease(data)
            if error.value:
                self.cf.CFRelease(error)

    def process(self, pid):
        value = C.c_int32(pid)
        obj = self.uint(1, "id2p", qualifier=value)
        if not obj:
            raise RuntimeError(
                f"PID {pid} has no Core Audio process object. "
                "Its audio engine must be initialized first."
            )
        return obj

    def list_processes(self):
        result = []
        for obj in self.object_ids(1, "prs#"):
            try:
                result.append(
                    {
                        "object_id": obj,
                        "pid": self.uint(obj, "ppid"),
                        "bundle_id": self.string(obj, "pbid"),
                        "output_running": bool(self.uint(obj, "piro")),
                        "input_running": bool(self.uint(obj, "piri")),
                    }
                )
            except RuntimeError as exc:
                result.append({"object_id": obj, "error": str(exc)})
        return result

    def list_devices(self):
        result = []
        default_input = self.uint(1, "dIn ")
        default_output = self.uint(1, "dOut")
        system_output = self.uint(1, "sOut")
        for obj in self.object_ids(1, "dev#"):
            try:
                result.append(
                    {
                        "object_id": obj,
                        "name": self.string(obj, "lnam"),
                        "uid": self.string(obj, "uid "),
                        "default_input": obj == default_input,
                        "default_output": obj == default_output,
                        "system_output": obj == system_output,
                        "input_streams": self.object_ids(obj, "stm#", "inpt"),
                        "output_streams": self.object_ids(obj, "stm#", "outp"),
                    }
                )
            except RuntimeError as exc:
                result.append({"object_id": obj, "error": str(exc)})
        return result
