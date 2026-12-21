"""Load the benchmark JVM configuration."""
import hashlib
import json
from pathlib import Path, PurePosixPath

DEFAULT_PATH = Path(__file__).resolve().parents[1]/'config-v2.json'
STANDARD = dict(java_executable='/opt/boot27/bin/java', jdk_build='27+35-2325',
                jvm=['-Xms16m', '-Xmx80m', '-XX:+UseG1GC', '-Duser.timezone=UTC'])
# Optional keys. "aot_cache": true trains a JDK AOT cache for every Java candidate in the guest before the
# measured rounds and runs them with it. "short_run": true measures each app for 60 seconds after a
# 10-second light load and a 30-second warm-up (see custom-runs.md). Either makes the run a custom experiment.
OPTIONAL = ('aot_cache', 'short_run')


def validate(settings):
    if not isinstance(settings, dict) or not (
            STANDARD.keys() <= settings.keys() <= STANDARD.keys() | set(OPTIONAL)):
        raise ValueError('Configuration must contain exactly: ' + ', '.join(sorted(STANDARD))
                         + ' (optional: ' + ', '.join(OPTIONAL) + ')')
    for key in OPTIONAL:
        if key in settings:
            if not isinstance(settings[key], bool):
                raise ValueError(f'{key} must be true or false')
            if not settings[key]:
                # false is the default: keep the standard configuration (and its hash) for it
                settings = {name: value for name, value in settings.items() if name != key}
    java = settings['java_executable']
    if not isinstance(java, str) or not PurePosixPath(java).is_absolute() or '\0' in java:
        raise ValueError('java_executable must be an absolute guest path')
    build = settings['jdk_build']
    if not isinstance(build, str) or not build or any(c.isspace() for c in build):
        raise ValueError('jdk_build must be the expected Java build identifier')
    flags = settings['jvm']
    if not isinstance(flags, list) or any(
        not isinstance(flag, str) or len(flag) <= 2 or '\0' in flag
        or not flag.startswith(('-X', '-D')) for flag in flags
    ):
        raise ValueError('jvm must be an array of -X, -XX or -D arguments')
    return settings


def load(path=None):
    path = DEFAULT_PATH if path is None else path
    try:
        return validate(json.loads(path.read_text()))
    except (OSError, ValueError) as exc:
        raise ValueError(f'{path}: {exc}') from exc


def sha256(config):
    encoded = json.dumps(config, sort_keys=True, separators=(',', ':')).encode('utf-8')
    return hashlib.sha256(encoded).hexdigest()
