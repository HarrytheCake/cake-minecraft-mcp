import pytest


@pytest.fixture(autouse=True)
def plenty_of_memory(monkeypatch):
    """The tests must not depend on what else runs on this PC."""
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: 32 << 30)
