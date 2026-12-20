"""Shared call admission. The server serializes updates on a single event loop."""


class VoiceGateway:
    def __init__(self, factory):
        self.factory = factory
        self.owner = None


def diagnostic(event, **fields):
    # Log event names only. Never write microphone data, message text or session IDs.
    print(event, flush=True)
