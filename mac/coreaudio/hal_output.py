"""Verify the dedicated virtual device before routing any watch audio."""

import ctypes as C

UID = "BlackHole2ch_UID"
NAME = "BlackHole 2ch"
RATE = 48000


def verify_hal(native, uid):
    """Read-only exact UID, channel and input eligibility validation."""
    from coreaudio_tap import ASBD, output_clock_uid

    if uid != UID:
        raise ValueError("Only the explicitly requested BlackHole2ch_UID is supported")
    matches = [d for d in native.list_devices() if d.get("uid") == uid]
    if len(matches) != 1 or matches[0].get("name") != NAME:
        raise RuntimeError("Exact BlackHole 2ch device is absent or ambiguous")
    device = matches[0]["object_id"]
    if not native.uint(device, "livn") or any(
        native.uint(device, "dflt", scope) != 1 for scope in ("inpt", "outp")
    ):
        raise RuntimeError("BlackHole is not alive or eligible for input/output")
    for scope in ("inpt", "outp"):
        channels = 0
        for stream in native.object_ids(device, "stm#", scope):
            raw = native.property_bytes(stream, "sfmt")
            if len(raw) != C.sizeof(ASBD):
                raise RuntimeError("Unexpected stream format layout")
            channels += ASBD.from_buffer_copy(raw).channels_per_frame
        if channels != 2:
            raise RuntimeError("BlackHole must have exactly two input/output channels")
    # Frozen reply worker requires an output-only speaker clock. Never change it.
    clock_uid = output_clock_uid(native, native.uint(1, "dOut"))
    if clock_uid == uid:
        raise RuntimeError("BlackHole must not be the default output")
    return {
        "uid": uid,
        "name": NAME,
        "device_id": device,
        "public": True,
        "channels": 2,
        "sample_rate": RATE,
        "clock_output_uid": clock_uid,
        "input_eligible": True,
        "turn_sync": "best_effort_250ms_lead_in",
    }


def output_index(devices, apis):
    matches = [(i, d) for i, d in enumerate(devices) if d.get("name") == NAME]
    if len(matches) != 1:
        raise RuntimeError("BlackHole PortAudio device is absent or ambiguous")
    index, device = matches[0]
    api = device.get("hostapi")
    if (
        type(api) is not int
        or not 0 <= api < len(apis)
        or apis[api].get("name") != "Core Audio"
        or device.get("max_input_channels") != 2
        or device.get("max_output_channels") != 2
    ):
        raise RuntimeError("BlackHole PortAudio layout is not Core Audio stereo")
    return index
