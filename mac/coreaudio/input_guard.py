"""Give only an explicit WearDots call a temporary default input. No audio samples or volume changes."""

import argparse
import asyncio
import fcntl
import hashlib
import json
import os
from pathlib import Path
import select
import signal
import subprocess
import sys
import time
import uuid

LOOP = "BlackHole2ch_UID"
SWITCH = next(
    (
        p
        for p in ("/opt/homebrew/bin/SwitchAudioSource", "/usr/local/bin/SwitchAudioSource")
        if os.access(p, os.X_OK)
    ),
    "/opt/homebrew/bin/SwitchAudioSource",
)
TTL = 12.0


def fingerprint(uid):
    return hashlib.sha256(uid.encode("utf8")).hexdigest()


class RouteError(RuntimeError):
    pass


class Hardware:
    def __init__(self):
        from coreaudio_tap import Native

        self.native = Native()
        self.pump = self.native.run_loop_pump()

    def current(self):
        return self.native.string(self.native.uint(1, "dIn "), "uid ")

    def inputs(self):
        return {
            x["uid"]: x["object_id"]
            for x in self.native.list_devices()
            if x.get("input_streams") and x.get("uid")
        }

    def occupied(self, accepted):
        return any(
            p.get("input_running") and p.get("pid") not in accepted
            for p in self.native.list_processes()
        )

    def change(self, expected, desired):
        # Use the exact current numeric object ID, not a substring of an audio device name.
        device = self.inputs().get(desired)
        if not device or self.current() != expected:
            raise RouteError("input_changed")
        subprocess.run(
            [SWITCH, "-t", "input", "-i", str(device)],
            check=True,
            timeout=2,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        until = time.monotonic() + 0.8
        while time.monotonic() < until:
            self.pump(0.025)
            if self.current() == desired:
                return
        raise RouteError("input_switch_failed")


class Lease:
    def __init__(self, hardware, directory):
        self.hw = hardware
        self.journal = directory / "watch-input.restore"

    def recover(self):
        if not self.journal.exists():
            return
        if self.hw.current() == LOOP:
            saved = self.journal.read_text().strip()
            inputs = self.hw.inputs()
            old = next((uid for uid in inputs if fingerprint(uid) == saved), None)
            if not old and "BuiltInMicrophoneDevice" in inputs:
                old = "BuiltInMicrophoneDevice"
            if not old or old == LOOP:
                raise RouteError("restore_failed")
            self.hw.change(LOOP, old)
        # A user-chosen third device always wins.
        self.journal.unlink(missing_ok=True)

    def acquire(self):
        self.recover()
        old = self.hw.current()
        inputs = self.hw.inputs()
        if not old or old not in inputs or LOOP not in inputs:
            raise RouteError("input_missing")
        if self.hw.occupied(set()):
            raise RouteError("input_busy")
        if old == LOOP:
            return  # Already the user's choice.
        # Persist only a digest before switching. A replacement bridge can recover after forced exits.
        with self.journal.open("x") as stream:
            stream.write(fingerprint(old))
            stream.flush()
            os.fsync(stream.fileno())
        if self.hw.occupied(set()):
            raise RouteError("input_busy")
        self.hw.change(old, LOOP)

    def check(self, allowed):
        if self.hw.current() != LOOP:
            raise RouteError("input_changed")
        if self.hw.occupied(allowed):
            raise RouteError("input_busy")


def emergency_end(directory, owner):
    """On parent death or interrupted routing, ask only this session's exact tab to hang up."""
    if not owner:
        return
    try:
        if str(uuid.UUID(owner)) != owner:
            return
        live = json.loads((directory / "call.json").read_text())
        if live.get("id") != owner:
            return
        sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
        from call_control import CallControl

        control = CallControl(directory)
        control.lease = owner
        asyncio.run(control.send("hangup", timeout=3))
    except (OSError, RuntimeError, ValueError, AttributeError):
        return


def maintain(lease, allowed, halt):
    """Stdin is the lifetime of this call. An orphan gets EOF even on parent SIGKILL."""
    clean = False
    if not select.select([sys.stdin.buffer], [], [], 2)[0]:
        return
    owner = sys.stdin.buffer.readline(64).decode().strip()
    if not owner:
        return
    try:
        lease.acquire()
        print("ready", flush=True)
        latest = time.monotonic()
        while not halt[0]:
            readable, _, _ = select.select([sys.stdin.buffer], [], [], 0.25)
            if readable:
                cmd = os.read(sys.stdin.fileno(), 4096)
                if not cmd or b"x" in cmd:
                    clean = b"x" in cmd
                    return
                latest = time.monotonic()
            if time.monotonic() - latest > TTL:
                return
            lease.check(allowed)
    except RouteError as exc:
        print(str(exc), flush=True)
    finally:
        try:
            if not clean:
                emergency_end(lease.journal.parent, owner)
        finally:
            lease.recover()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--recover", action="store_true")
    parser.add_argument("--call", nargs="+", type=int)
    opts = parser.parse_args()
    os.umask(0o077)
    halt = [False]
    for s in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
        signal.signal(s, lambda *_: halt.__setitem__(0, True))
    with (opts.directory / "watch-input.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("input_busy", flush=True)
            return
        lease = Lease(Hardware(), opts.directory)
        if opts.recover:
            lease.recover()
        elif opts.call and os.getppid() != 1:
            maintain(lease, set(opts.call), halt)


class InputGuard:
    def __init__(self, directory):
        self.directory = directory
        self.process = None
        self.deadline = 0
        self.failure = None

    async def acquire(self, family, owner):
        # New session keeps restoration alive when launchd ends the bridge process group.
        self.process = subprocess.Popen(
            [
                sys.executable,
                "-B",
                __file__,
                str(self.directory),
                "--call",
                str(os.getpid()),
                *map(str, family),
            ],
            start_new_session=True,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            bufsize=0,
        )
        p = self.process
        p.stdin.write((owner + "\n").encode("ascii"))
        for _ in range(160):
            if select.select([p.stdout], [], [], 0)[0]:
                line = p.stdout.readline().decode().strip()
                if line != "ready":
                    raise RouteError(line or "input_switch_failed")
                return
            await asyncio.sleep(0.025)
        raise RouteError("input_switch_failed")

    def valid(self):
        p = self.process
        if p is None or self.failure:
            return False
        if select.select([p.stdout], [], [], 0)[0]:
            self.failure = p.stdout.readline().decode().strip() or "input_changed"
            return False
        if time.monotonic() >= self.deadline:
            self.deadline = time.monotonic() + 1
            try:
                p.stdin.write(b".")
            except OSError:
                self.failure = "input_changed"
                return False
        return True

    def recover_child(self):
        """If the guard itself died, let a fresh process take its lock and restore."""
        if not (self.directory / "watch-input.restore").exists():
            return True
        try:
            subprocess.run(
                [sys.executable, "-B", __file__, str(self.directory), "--recover"],
                timeout=5,
                check=True,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            return not (self.directory / "watch-input.restore").exists()
        except (OSError, subprocess.SubprocessError):
            return False

    async def release(self):
        p, self.process = self.process, None
        if p is None:
            return True
        try:
            p.stdin.write(b"x")
        except OSError:
            pass
        p.stdin.close()
        try:
            await asyncio.to_thread(p.wait, timeout=5)
            return await asyncio.to_thread(self.recover_child)
        except subprocess.TimeoutExpired:
            return False
        finally:
            p.stdout.close()


if __name__ == "__main__":
    main()
