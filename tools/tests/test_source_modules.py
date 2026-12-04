import tempfile
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import validate_source


class TranslationChecksTest(unittest.TestCase):
    def test_capability_identifiers_are_not_translation_requirements(self):
        with tempfile.TemporaryDirectory() as folder:
            res = Path(folder)
            (res / 'values').mkdir()
            (res / 'values-pt').mkdir()
            (res / 'values/strings.xml').write_text(
                '<resources><string-array name="android_wear_capabilities" translatable="false">'
                '<item>cp_companion_watch</item></string-array><string name="seat">Seat</string></resources>')
            (res / 'values-pt/strings.xml').write_text('<resources><string name="seat">Lugar</string></resources>')
            with patch.object(validate_source, 'ERRORS', []) as errors:
                validate_source.check_translation_parity(res)
                self.assertEqual([], errors)

    def test_watch_user_text_still_requires_portuguese(self):
        with tempfile.TemporaryDirectory() as folder:
            res = Path(folder)
            (res / 'values').mkdir()
            (res / 'values/strings.xml').write_text('<resources><string name="seat">Seat</string></resources>')
            with patch.object(validate_source, 'ERRORS', []) as errors:
                validate_source.check_translation_parity(res)
                self.assertEqual(['Portuguese resource missing: string/seat'], errors)


if __name__ == '__main__':
    unittest.main()
