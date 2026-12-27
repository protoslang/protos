#!/usr/bin/env python3
# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/protoslang/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

"""Tests of scripts/automation/toml_test_projection.protos (offline, on a copy)."""

from __future__ import print_function

import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


REPO_ROOT = Path(__file__).resolve().parents[2]
PROJECTION = REPO_ROOT / "scripts/automation/toml_test_projection.protos"
PROTOS = os.environ.get("RELEASED_PROTOS", "protos")
OFFICIAL_DIR = "protos/tests/conformance/library/toml/official"
UPSTREAM_DIR = OFFICIAL_DIR + "/upstream/v2.2.0"
SUITE_DIR = OFFICIAL_DIR + "/suite"
HARNESS_NAME = "Harness.protos"
MANIFEST_PATH = "protos/tests/conformance/manifest.tsv"
MANIFEST_PREFIX = "library/toml/official/suite/"
SELECTOR_NAME = "files-toml-1.1.0"
COPIED = (OFFICIAL_DIR, MANIFEST_PATH)
COUNTS = "OK (884 executable, 11 not applicable, 895 logical cases, 895 retained files)"
NOT_APPLICABLE = "NOT_APPLICABLE_INPUT_DOMAIN"
NOT_APPLICABLE_CASES = [
    "invalid/encoding/bad-codepoint",
    "invalid/encoding/bad-utf8-at-end",
    "invalid/encoding/bad-utf8-in-array",
    "invalid/encoding/bad-utf8-in-comment",
    "invalid/encoding/bad-utf8-in-multiline",
    "invalid/encoding/bad-utf8-in-multiline-literal",
    "invalid/encoding/bad-utf8-in-string",
    "invalid/encoding/bad-utf8-in-string-literal",
    "invalid/encoding/bom-not-at-start-01",
    "invalid/encoding/bom-not-at-start-02",
    "invalid/encoding/utf16-bom",
]
LITERAL = re.compile(r'"(?:[^"\\]|\\.)*"')
# The arguments of the calls that a test makes: literals joined with `+`.
ARGUMENT = re.compile(LITERAL.pattern + r"(?:\s*\+\s*" + LITERAL.pattern + ")*")
ESCAPE = re.compile(r'\\(u\{([0-9A-F]{1,6})\}|.)')
SIMPLE_ESCAPES = {"\\": "\\", '"': '"', "n": "\n", "r": "\r", "t": "\t"}


def decode_literal(literal):
    """Decode one double-quoted Protos literal produced by the """
    assert literal.startswith('"') and literal.endswith('"'), literal
    body = literal[1:-1]

    def replace(match):
        if match.group(2):
            return chr(int(match.group(2), 16))
        return SIMPLE_ESCAPES[match.group(1)]

    unescaped = ESCAPE.sub(replace, body)
    assert '"' not in ESCAPE.sub("", body), literal
    return unescaped


class ProjectionTest(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        for relative in COPIED:
            source = REPO_ROOT / relative
            target = self.root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            if source.is_dir():
                shutil.copytree(str(source), str(target))
            else:
                shutil.copyfile(str(source), str(target))
        self.upstream = self.root / UPSTREAM_DIR
        self.suite = self.root / SUITE_DIR

    def tearDown(self):
        self.temp.cleanup()

    def run_projection(self, command):
        return subprocess.run(
            [PROTOS, str(PROJECTION), "--root", str(self.root), command],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding="utf-8")

    def succeed(self, command):
        result = self.run_projection(command)
        self.assertEqual(0, result.returncode, result.stderr)
        return result.stdout

    def assertCheckFails(self, fragment):
        result = self.run_projection("check")
        self.assertEqual(1, result.returncode, result.stdout)
        self.assertIn(fragment, result.stderr)

    def cases(self):
        """The rows of CASES.tsv, which `check` confirms."""
        lines = (self.upstream / "CASES.tsv").read_text(encoding="utf-8").splitlines()
        return [line.split("\t") for line in lines if line and not line.startswith("#")]

    def tests(self):
        """The text of each generated test, by name."""
        result = {}
        for path in self.suite.glob("*.protos"):
            if path.name == HARNESS_NAME:
                continue
            blocks = re.split(r'\n    Test\("([^"]*)", ', path.read_text(encoding="utf-8"))
            for name, body in zip(blocks[1::2], blocks[2::2]):
                self.assertNotIn(name, result)
                result[name] = body
        return result

    def test_repository_projection_is_current(self):
        self.assertIn(COUNTS, self.succeed("check"))

    def test_exact_case_inventory(self):
        groups = {}
        for name, direction, classification, test, _, _ in self.cases():
            groups.setdefault((direction, classification), []).append((name, test))
        executable = {key[0]: len(rows) for key, rows in groups.items()
                      if key[1] == "EXECUTABLE"}
        self.assertEqual(
            {"decoder-valid": 214, "encoder": 214, "decoder-invalid": 456}, executable)
        excluded = groups[("decoder-invalid", NOT_APPLICABLE)]
        self.assertEqual(NOT_APPLICABLE_CASES, [name for name, _ in excluded])
        self.assertEqual({"-"}, {test for _, test in excluded})
        invalid = [test for _, test in groups[("decoder-invalid", "EXECUTABLE")]]
        for name in ("ideographic-space", "utf16-comment", "utf16-key"):
            self.assertIn("invalid/encoding/" + name, invalid)

    def test_generation_from_nothing_is_deterministic(self):
        def derived():
            return {path.relative_to(self.root): path.read_bytes()
                    for path in (self.root / OFFICIAL_DIR).rglob("*") if path.is_file()}
        before = derived()
        for path in self.suite.glob("*valid-*.protos"):
            path.unlink()
        (self.upstream / "CASES.tsv").unlink()
        self.succeed("generate")
        self.assertEqual(before, derived())

    def test_generate_repairs_stale_derived_files(self):
        shard = self.suite / "valid-bool.protos"
        shard.write_bytes(shard.read_bytes() + b"// edited\n")
        (self.suite / "valid-extra.protos").write_bytes(b"tests: []\n")
        self.assertCheckFails("stale")
        self.succeed("generate")
        self.succeed("check")

    def test_changed_fixture_fails(self):
        fixture = self.upstream / "tests/valid/bool/bool.toml"
        # Same length, so only the content digest can detect the change.
        fixture.write_bytes(fixture.read_bytes().replace(b"f = false", b"g = false"))
        self.assertCheckFails("snapshot digest")

    def test_regenerated_checksums_cannot_absorb_fixture_change(self):
        fixture = self.upstream / "tests/valid/bool/bool.json"
        fixture.write_bytes(fixture.read_bytes().replace(b'"f":', b'"g":'))
        self.succeed("generate")
        self.assertCheckFails("snapshot digest")

    def test_missing_fixture_fails(self):
        (self.upstream / "tests/invalid/bool/wrong-case-true.toml").unlink()
        self.assertCheckFails("differs from selector")

    def test_extra_fixture_fails(self):
        (self.upstream / "tests/valid/bool/extra.toml").write_bytes(b"")
        self.assertCheckFails("differs from selector")

    def test_changed_selector_fails(self):
        selector = self.upstream / SELECTOR_NAME
        selector.write_bytes(selector.read_bytes() + b"valid/x.toml\n")
        self.assertCheckFails("pinned blob")

    def test_changed_license_fails(self):
        license_path = self.upstream / "LICENSE"
        license_path.write_bytes(license_path.read_bytes() + b"\n")
        self.assertCheckFails("pinned blob")

    def test_not_applicable_set_is_mechanical_and_pinned(self):
        fixture = self.upstream / "tests/invalid/encoding/utf16-bom.toml"
        fixture.write_bytes(b"# now valid UTF-8\n")
        self.assertCheckFails("not-applicable set")

    def test_stale_shard_fails(self):
        shard = self.suite / "invalid-key.protos"
        shard.write_bytes(shard.read_bytes().replace(b"Harness.rejects", b"Harness.decodes", 1))
        self.assertCheckFails("stale")

    def test_unexpected_suite_file_fails(self):
        (self.suite / "notes.txt").write_bytes(b"")
        self.assertCheckFails("suite directory content")

    def test_missing_harness_fails(self):
        (self.suite / HARNESS_NAME).unlink()
        self.assertCheckFails("suite directory content")

    def test_unexpected_upstream_file_fails(self):
        (self.upstream / "README.md").write_bytes(b"")
        self.assertCheckFails("upstream directory content")

    def test_manifest_must_list_every_shard(self):
        manifest = self.root / MANIFEST_PATH
        text = manifest.read_text(encoding="utf-8")
        line = MANIFEST_PREFIX + "valid-key.protos\tsuite-native\t-\n"
        self.assertIn(line, text)
        manifest.write_text(text.replace(line, ""), encoding="utf-8")
        self.assertCheckFails("manifest")

    def test_literals_round_trip_every_fixture(self):
        tests = self.tests()
        for name, direction, classification, test, _, fixtures in self.cases():
            if classification == NOT_APPLICABLE:
                continue
            pieces = [LITERAL.findall(argument) for argument in ARGUMENT.findall(tests[test])]
            texts = ["".join(map(decode_literal, literals)) for literals in pieces]
            expected = []
            paths = fixtures.split(",")
            if direction == "encoder":
                # The test starts from the JSON text; the TOML text is its peer.
                paths = [path for path in paths if path.endswith(".json")]
            for fixture in paths:
                expected.append((self.upstream / fixture).read_bytes().decode("utf-8"))
            self.assertEqual(expected, texts, name)
            for literal in sum(pieces, []):
                self.assertTrue(all(0x20 <= ord(c) < 0x7F for c in literal), name)

    def test_escape_forms(self):
        fixture = self.upstream / "tests/valid/bool/bool.toml"
        text = "\0\x7f\u3000\U0001F600\b\"\\".encode("utf-8")
        # Same length, because the inventory pins the number of bytes.
        fixture.write_bytes(text.ljust(len(fixture.read_bytes()), b"x"))
        self.succeed("generate")
        self.assertIn(r'"\u{0}\u{7F}\u{3000}\u{1F600}\u{8}\"\\x',
                      self.tests()["valid/bool/bool"])

    def test_generated_test_names_preserve_upstream_identity(self):
        names = sorted(self.tests())
        self.assertEqual(884, len(names))
        self.assertEqual(sorted(case[3] for case in self.cases() if case[3] != "-"), names)
        for name, direction, _, _, _, fixtures in self.cases():
            stem = fixtures.split(",")[0][len("tests/"):].rsplit(".", 1)[0]
            if direction == "encoder":
                stem = "encoder/" + stem[len("valid/"):]
            self.assertEqual(stem, name)


if __name__ == "__main__":
    unittest.main()
