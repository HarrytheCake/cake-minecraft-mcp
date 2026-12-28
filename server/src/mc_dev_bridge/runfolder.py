"""Prepares a dev client's run folder so it starts without questions."""
import shutil
from pathlib import Path

OPTIONS = {
    'guiScale': '2',  # so the probe knows where a button is
    'pauseOnLostFocus': 'false',
    'onboardAccessibility': 'false',
    'tutorialStep': 'none',
    'joinedFirstServer': 'true',
}


def prepare_run_folder(run_dir: Path) -> None:
    run_dir.mkdir(parents=True, exist_ok=True)
    options = run_dir / 'options.txt'
    backup = run_dir / 'options.txt.before-bridge'
    lines = []
    if options.exists():
        if not backup.exists():
            shutil.copy2(options, backup)
        lines = options.read_text(encoding='utf-8').splitlines()
    kept = [line for line in lines if line.split(':', 1)[0] not in OPTIONS]
    options.write_text('\n'.join(kept + [f'{k}:{v}' for k, v in OPTIONS.items()]) + '\n', encoding='utf-8')
