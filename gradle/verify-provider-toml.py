#!/usr/bin/env python3
"""Verify the declared Forge mod identity, not dependency tables or comments."""
import sys
import tomllib

LIMIT = 1 << 20


def require_mod_id(metadata: bytes, expected: str) -> None:
    if not metadata or len(metadata) > LIMIT:
        raise ValueError('Missing or oversized mods.toml')
    mods = tomllib.loads(metadata.decode('utf-8')).get('mods')
    if not isinstance(mods, list) or any(not isinstance(mod, dict) for mod in mods):
        raise ValueError('mods.toml does not contain a valid mods table array')
    ids = [mod.get('modId') for mod in mods]
    if any(not isinstance(mod_id, str) for mod_id in ids) or len(ids) != len(set(ids)) or expected not in ids:
        raise ValueError(f'Missing or ambiguous declared modId {expected!r}: {ids!r}')


def main():
    if len(sys.argv) != 2:
        raise SystemExit('Usage: verify-provider-toml.py EXPECTED_MOD_ID < mods.toml')
    try:
        require_mod_id(sys.stdin.buffer.read(LIMIT + 1), sys.argv[1])
    except ValueError as failure:
        raise SystemExit(f'Canonical provider mod identity differs: {failure}') from None


if __name__ == '__main__':
    main()
