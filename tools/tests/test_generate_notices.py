import io
import sys
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from generate_notices import embedded_notices


class EmbeddedNoticesTest(unittest.TestCase):
    def test_class_names_are_not_decoded_as_notice_text(self):
        nested = io.BytesIO()
        with zipfile.ZipFile(nested, 'w') as archive:
            archive.writestr('org/example/LICENSE.class', b'\xca\xfe\xba\xbe')
            archive.writestr('org/example/UserNotice.class', b'\xca\xfe\xba\xbe')
            archive.writestr('META-INF/LICENSE.txt', 'Example copyright and permission')
        aar = io.BytesIO()
        with zipfile.ZipFile(aar, 'w') as archive:
            archive.writestr('classes.jar', nested.getvalue())
        self.assertEqual(
            [('classes.jar!META-INF/LICENSE.txt', 'Example copyright and permission')],
            list(embedded_notices(aar.getvalue())),
        )


if __name__ == '__main__':
    unittest.main()
