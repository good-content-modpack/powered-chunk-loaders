from pathlib import Path
from runpy import run_path
import unittest

ROOT = Path(__file__).resolve().parent
validate = run_path(str(ROOT/'bootstrap-wrapper.py'))['pinned_version']


class WrapperPinsTest(unittest.TestCase):
    def test_canonical_pins_accept_even_without_a_local_wrapper_jar(self):
        self.assertEqual('8.8', validate((ROOT/'wrapper/gradle-wrapper.properties').read_text(encoding='ascii')))

    def test_duplicate_escaped_or_alternate_properties_are_rejected(self):
        original = (ROOT/'wrapper/gradle-wrapper.properties').read_text(encoding='ascii')
        for extra in ('distributionUrl=https://example.invalid/a.zip', ' distributionUrl : https://example.invalid/a.zip',
                      r'distribution\u0055rl=https://example.invalid/a.zip', 'distributionSha256Sum='+'0'*64):
            with self.subTest(extra=extra), self.assertRaisesRegex(RuntimeError, 'Ambiguous'):
                validate(original + '\n' + extra)
        with self.assertRaisesRegex(RuntimeError, 'Changed/missing'):
            validate(original.replace('distributionSha256Sum=', '#distributionSha256Sum='))


if __name__ == '__main__':
    unittest.main()
