from pathlib import Path
from runpy import run_path
import unittest

validate = run_path(str(Path(__file__).with_name('verify-provider-toml.py')))['require_mod_id']


class ProviderTomlTest(unittest.TestCase):
    def test_declared_mod_ids_use_toml_strings_not_a_dependency_regex(self):
        validate(b"[[mods]]\nmodId = 'expected'\n", 'expected')
        validate(b'[[mods]]\nmodId="actual"\n[[mods]]\nmodId="expected"\n', 'expected')
        with self.assertRaisesRegex(ValueError, 'declared modId'):
            validate(b'[[mods]]\nmodId="actual"\n# modId="expected"\n'
                     b'[[dependencies.actual]]\nmodId="expected"\n', 'expected')
        with self.assertRaisesRegex(ValueError, 'ambiguous'):
            validate(b'[[mods]]\nmodId="expected"\n[[mods]]\nmodId="expected"\n', 'expected')


if __name__ == '__main__':
    unittest.main()
