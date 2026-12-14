import io
import json
import sys
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from generate_notices import embedded_notices


class EmbeddedNoticesTest(unittest.TestCase):
    def test_indexed_notices_keep_each_component_and_exact_utf8_text(self):
        text = '© Example\n'
        data = f'\n\nA:\n\n{text}\n\nB:\n\n{text}'.encode()
        length = len(text.encode())
        index = {'B': {'start': 12 + length, 'length': length}, 'A': {'start': 6, 'length': length}}
        self.assertEqual(self.bundle_notices(data, index), [
            ('third_party_licenses.txt / A', text), ('third_party_licenses.txt / B', text),
        ])

    def test_partial_or_invalid_index_preserves_full_notice(self):
        data = b'\n\nA:\n\nMIT\nUnindexed attribution'
        for index in ({'A': {'start': 6, 'length': 3}}, {'A': {}}, [], {'A': {'start': 0, 'length': len(data)}}):
            self.assertEqual(self.bundle_notices(data, index), [('third_party_licenses.txt', data.decode().strip())])

    def bundle_notices(self, data, index):
        aar = io.BytesIO()
        with zipfile.ZipFile(aar, 'w') as archive:
            archive.writestr('third_party_licenses.txt', data)
            archive.writestr('third_party_licenses.json', json.dumps(index))
        notices = list(embedded_notices(aar.getvalue()))
        self.assertIn(('third_party_licenses.json', json.dumps(index)), notices)
        return [item for item in notices if item[0].startswith('third_party_licenses.txt')]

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
