from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class SourceEncodingTests(unittest.TestCase):
    def test_all_shipped_java_sources_decode_as_build_encoding(self):
        failures = []
        for source in (ROOT / 'src/main/java').rglob('*.java'):
            try:
                source.read_bytes().decode('utf-8')
            except UnicodeDecodeError:
                failures.append(str(source.relative_to(ROOT)))
        self.assertEqual([], failures, 'build.sh explicitly compiles every source as UTF-8')


if __name__ == '__main__':
    unittest.main()
