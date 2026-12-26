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


"""Bounded subprocess and deterministic cleanup tests for the shared JVM launcher."""

import contextlib
import io
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import truffle_jvm_launch as launch  # noqa: E402


class RunCliTest(unittest.TestCase):

    def test_combined_output_exit_status_environment_and_capture(self):
        for code in (0, 7):
            with self.subTest(code=code), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                script = ("import os, sys; "
                          "print(os.environ['PROTOS_HOME'], flush=True); "
                          "print(os.getcwd(), flush=True); "
                          "sys.stdout.buffer.write(b'out\\n'); sys.stdout.flush(); "
                          "sys.stderr.buffer.write(b'err\\n'); sys.stderr.flush(); "
                          "sys.exit(%d)" % code)
                displayed = io.StringIO()
                with contextlib.redirect_stderr(displayed):
                    status, output, elapsed = launch.run_cli(root, [sys.executable, "-c", script], 10)
                self.assertEqual(status, code)
                self.assertEqual(output, "%s\n%s\nout\nerr\n" % (root, root))
                self.assertEqual(displayed.getvalue(), output)
                self.assertGreaterEqual(elapsed, 0)

    def test_incremental_utf8_is_not_replaced_at_poll_boundaries(self):
        process = mock.MagicMock()
        process.__enter__.return_value = process
        process.returncode = 0
        sink = None
        calls = 0

        def start(*args, **kwargs):
            nonlocal sink
            sink = kwargs["stdout"]
            return process

        def wait(timeout=None):
            nonlocal calls
            calls += 1
            if calls == 1:
                sink.write(b"A\xf0\x9f")
                sink.flush()
                raise subprocess.TimeoutExpired("child", timeout)
            self.assertEqual(displayed.getvalue(), "A")
            sink.write(b"\x98\x80B\xff")
            sink.flush()
            return 0

        process.wait.side_effect = wait
        displayed = io.StringIO()
        with tempfile.TemporaryDirectory() as directory, \
                mock.patch.object(launch.subprocess, "Popen", side_effect=start), \
                contextlib.redirect_stderr(displayed):
            status, output, _ = launch.run_cli(Path(directory), ["child"], 10)
        self.assertEqual(status, 0)
        self.assertEqual(output, "A\U0001f600B\ufffd")
        self.assertEqual(displayed.getvalue(), output)
        process.kill.assert_not_called()

    def test_timeout_kills_reaps_and_retains_all_partial_bytes(self):
        real_popen = subprocess.Popen
        children = []

        def start(*args, **kwargs):
            process = real_popen(*args, **kwargs)
            children.append(process)
            return process

        script = "import sys, time; sys.stdout.buffer.write(b'partial\\n\\xf0\\x9f'); sys.stdout.flush(); time.sleep(30)"
        displayed = io.StringIO()
        with tempfile.TemporaryDirectory() as directory, \
                mock.patch.object(launch.subprocess, "Popen", side_effect=start), \
                contextlib.redirect_stderr(displayed):
            with self.assertRaises(subprocess.TimeoutExpired) as raised:
                launch.run_cli(Path(directory), [sys.executable, "-c", script], 3)
        self.assertEqual(raised.exception.output, b"partial\n\xf0\x9f")
        self.assertEqual(displayed.getvalue(), "partial\n\ufffd")
        self.assertEqual(len(children), 1)
        self.assertIsNotNone(children[0].poll())
        self.assertNotEqual(children[0].returncode, 0)

    def test_interruption_kills_reaps_and_drains_output_written_at_exit(self):
        process = mock.MagicMock()
        process.__enter__.return_value = process
        sink = None
        calls = 0

        def start(*args, **kwargs):
            nonlocal sink
            sink = kwargs["stdout"]
            return process

        def wait(timeout=None):
            nonlocal calls
            calls += 1
            if calls == 1:
                sink.write(b"before\n")
                sink.flush()
                raise KeyboardInterrupt()
            sink.write(b"after\n")
            sink.flush()
            return -9

        process.wait.side_effect = wait
        displayed = io.StringIO()
        with tempfile.TemporaryDirectory() as directory, \
                mock.patch.object(launch.subprocess, "Popen", side_effect=start), \
                contextlib.redirect_stderr(displayed):
            with self.assertRaises(KeyboardInterrupt):
                launch.run_cli(Path(directory), ["child"], 10)
        process.kill.assert_called_once_with()
        self.assertEqual(process.wait.call_count, 2)
        self.assertEqual(displayed.getvalue(), "before\nafter\n")


class LauncherHostCompilerTest(unittest.TestCase):
    """bin/protos selects C2 for host code only for `protos test`, in both JVM layouts."""

    OPTION = "-XX:-UseJVMCICompiler"

    def launch(self, layout, arguments):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "bin").mkdir()
            shutil.copy(Path(__file__).resolve().parents[2] / "bin" / "protos", root / "bin")
            if layout == "distribution":
                (root / "lib").mkdir()
                (root / "lib" / "protos.jar").touch()
                (root / "RUNTIME.txt").write_text(
                    "java_feature=25\njava_version=25.0.1\njava_vendor_contains=GraalVM\n",
                    encoding="utf-8")
            else:
                (root / "target" / "maven-archiver").mkdir(parents=True)
                (root / "target" / "maven-archiver" / "pom.properties").write_text(
                    "artifactId=protos\nversion=1\n", encoding="utf-8")
                (root / "target" / "protos-1.jar").touch()
                (root / "target" / "runtime").mkdir()
                for name in ("truffle-runtime-1.jar", "truffle-compiler-1.jar"):
                    (root / "target" / "runtime" / name).touch()
            java = root / "java"
            java.write_text(
                "#!/bin/sh\n"
                "if [ \"$1\" = -XshowSettings:properties ]; then\n"
                "    echo '    java.specification.version = 25'\n"
                "    echo '    java.version = 25.0.1'\n"
                "    echo '    java.vendor = GraalVM'\n"
                "    exit 0\n"
                "fi\n"
                "printf '%s\\n' \"$@\"\n",
                encoding="utf-8")
            java.chmod(0o755)
            environment = dict(os.environ, PROTOS_JAVA=str(java))
            output = subprocess.run(
                ["sh", str(root / "bin" / "protos")] + arguments, env=environment,
                stdout=subprocess.PIPE, universal_newlines=True, check=True).stdout.splitlines()
        main = next(index for index, value in enumerate(output) if value.endswith(".ProtosCli"))
        self.assertEqual(output[main + 1:], arguments)
        return output[:main]

    def test_only_the_test_command_changes_the_host_compiler(self):
        providers = "/plugins/a b.jar"
        for layout in ("checkout", "distribution"):
            for arguments, selected in (
                    (["test"], True),
                    (["test", "--project", "a b"], True),
                    (["--foreign-provider-path", providers, "test", "--tui"], True),
                    ([], False),
                    (["run", "test"], False),
                    (["test.protos"], False),
                    (["--foreign-provider-path", providers, "run", "test"], False)):
                with self.subTest(layout=layout, arguments=arguments):
                    options = self.launch(layout, arguments)
                    self.assertEqual(self.OPTION in options, selected)
                    self.assertNotIn("", options)


if __name__ == "__main__":
    unittest.main(verbosity=1)
