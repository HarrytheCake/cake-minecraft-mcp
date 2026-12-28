"""Prepares a dev client's run folder so it starts without questions."""
from pathlib import Path

from .files import write_whole

OPTIONS = {
    b'guiScale': b'2',  # so the probe knows where a button is
    b'pauseOnLostFocus': b'false',
    b'onboardAccessibility': b'false',
    b'tutorialStep': b'none',
    b'joinedFirstServer': b'true',
}


def prepare_run_folder(run_dir: Path) -> None:
    """Changes only our lines. The rest stays as bytes: old versions write the PC's own encoding, not UTF-8."""
    run_dir.mkdir(parents=True, exist_ok=True)
    options = run_dir / 'options.txt'
    backup = run_dir / 'options.txt.before-bridge'
    before = options.read_bytes() if options.exists() else b''
    if before and not backup.exists():
        write_whole(backup, before)
    kept = b''.join(line for line in before.splitlines(keepends=True) if line.split(b':', 1)[0] not in OPTIONS)
    if kept and not kept.endswith(b'\n'):
        kept += b'\n'
    after = kept + b''.join(b'%s:%s\n' % entry for entry in OPTIONS.items())
    if after != before:
        write_whole(options, after)
