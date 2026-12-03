#!/usr/bin/env python3
"""Fail-closed tests for the exact-JAR native bootstrap release gate.

Fixtures exercise evidence rejection and workflow mutations. They do not claim
to execute a native server; the workflow runs that proof before raw upload.
"""
import importlib.util
import hashlib
import io
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch
import zipfile


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("native_bootstrap_probe", ROOT / "scripts/native_bootstrap_probe.py")
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)

POLICY = "Verify native Kotlin bootstrap gate and rejection controls"
STAGE = "Stage and verify canonical shaded JAR"
CORE = "Build exact Slimefun Legacy runtime for native bootstrap"
JAVA = "Set up Java 21 native runtime"
NATIVE = "Verify isolated Kotlin bootstrap on Paper 1.21.11"
EVIDENCE = "Retain exact native bootstrap evidence"
UPLOAD = "Upload canonical raw JAR artifact"
PUBLISH = "Publish distinct immutable version tag only"


def workflow_steps(text):
    matches = list(re.finditer(r"(?m)^      - name: (.+)$", text))
    result = []
    for index, match in enumerate(matches):
        end = matches[index + 1].start() if index + 1 < len(matches) else len(text)
        result.append((match.group(1), text[match.start():end]))
    return result


def verify_workflow(text):
    steps = workflow_steps(text)
    names = [name for name, _ in steps]
    for name in (POLICY, STAGE, CORE, JAVA, NATIVE, EVIDENCE, UPLOAD, PUBLISH):
        if names.count(name) != 1:
            raise ValueError("Missing or duplicated required native release step: " + name)
    positions = [names.index(name) for name in (POLICY, STAGE, CORE, JAVA, NATIVE, EVIDENCE, UPLOAD, PUBLISH)]
    if positions != sorted(positions):
        raise ValueError("Native proof must precede canonical upload and publication")
    if names[names.index(NATIVE):names.index(UPLOAD)] != [NATIVE, EVIDENCE]:
        raise ValueError("No later build or mutation may replace the native-tested staged JAR")
    blocks = dict(steps)
    if "test_native_bootstrap_gate.py' -v" not in blocks[POLICY]:
        raise ValueError("Native gate rejection controls must run")
    native = blocks[NATIVE]
    for fragment in (
        "set -euo pipefail", "python3 scripts/native_bootstrap_probe.py",
        "source .deps/Slimefun-Legacy/scripts/runtime_download.sh",
        "PAPER_BOOTSTRAP_URL=\"$(python3 -c 'from scripts.native_bootstrap_probe import PAPER_URL; print(PAPER_URL)')\"",
        'runtime_download "$PAPER_BOOTSTRAP_URL" "$RUNNER_TEMP/fastmachines-paper-1.21.11-132.jar"',
        '--addon "dist/${OUTPUT_NAME}" --addon-version "$VERSION"',
        '--addon-source "$(git rev-parse HEAD)"',
        "--core native-bootstrap-inputs/Slimefun-Legacy.jar",
        '--core-source "$(cat native-bootstrap-inputs/core-source.txt)"',
        '--core-version "$(cat native-bootstrap-inputs/core-version.txt)"',
        '--server-jar "$RUNNER_TEMP/fastmachines-paper-1.21.11-132.jar"',
        '--java-home "$JAVA_HOME" --work-dir "$RUNNER_TEMP/fastmachines-native-bootstrap"',
    ):
        if fragment not in native:
            raise ValueError("Native gate lost exact input/runtime binding: " + fragment)
    if native.index('runtime_download "$PAPER_BOOTSTRAP_URL"') > native.index("python3 scripts/native_bootstrap_probe.py"):
        raise ValueError("Pinned runtime provisioning must precede native verification")
    for name in (CORE, JAVA, NATIVE, UPLOAD):
        block = blocks[name]
        if re.search(r"(?m)^        (?:if|continue-on-error):", block) or "|| true" in block or "|| :" in block:
            raise ValueError("Required build/native/upload step cannot ignore or bypass failure")
    if "continue-on-error:" in text:
        raise ValueError("Build job cannot ignore native failures")
    for fragment in (
        "working-directory: .deps/Slimefun-Legacy",
        'export SOURCE_COMMIT="$(git rev-parse HEAD)"',
        'export SOURCE_DATE_EPOCH="$(git show -s --format=%ct HEAD)"',
        "sed -n 's/^projectVersion=//p' gradle.properties",
        './gradlew clean shadowJar -PprojectVersion="$CORE_VERSION" --no-daemon --no-build-cache --no-configuration-cache',
        'python3 scripts/check_bytecode_target.py "$CORE_JAR" --expected-java 21 --all-classes',
        'python3 scripts/verify_release_artifact.py "$CORE_JAR" --root .',
        'cp "$CORE_JAR" "$GITHUB_WORKSPACE/native-bootstrap-inputs/Slimefun-Legacy.jar"',
    ):
        if fragment not in blocks[CORE]:
            raise ValueError("Native core must be built from exact real source/version: " + fragment)
    if "ALBION-SNAPSHOT" in blocks[CORE] or "java-version: '21'" not in blocks[JAVA]:
        raise ValueError("Native gate cannot use API stub or Java25-only runtime")
    if "actions/upload-artifact@" not in blocks[EVIDENCE] or "if: always()" not in blocks[EVIDENCE]:
        raise ValueError("Native success/failure evidence must be retained")
    for fragment in (
        "fastmachines-native-bootstrap/*.json", "fastmachines-native-bootstrap/*.log",
        "native-bootstrap-inputs/Slimefun-Legacy.jar", "dist/${{ env.OUTPUT_NAME }}", "if-no-files-found: error",
    ):
        if fragment not in blocks[EVIDENCE]:
            raise ValueError("Missing native evidence/input retention: " + fragment)
    if "path: dist/${{ env.OUTPUT_NAME }}" not in blocks[UPLOAD] or "archive: false" not in blocks[UPLOAD]:
        raise ValueError("Canonical artifact must be the exact native-tested raw JAR")


class NativeWorkflowContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.workflow = (ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")

    def mutate(self, old, new):
        self.assertIn(old, self.workflow)
        with self.assertRaises(ValueError):
            verify_workflow(self.workflow.replace(old, new, 1))

    def test_current_gate(self):
        verify_workflow(self.workflow)

    def test_missing_native_proof_is_rejected(self):
        self.mutate("      - name: " + NATIVE, "      - name: Skip native proof")

    def test_native_proof_after_upload_is_rejected(self):
        steps = workflow_steps(self.workflow)
        native = dict(steps)[NATIVE]
        without = self.workflow.replace(native, "", 1)
        moved = without.replace("      - name: " + PUBLISH, native + "      - name: " + PUBLISH, 1)
        with self.assertRaises(ValueError):
            verify_workflow(moved)

    def test_tested_jar_cannot_be_replaced_before_upload(self):
        self.mutate("      - name: " + UPLOAD,
                    "      - name: Replace staged input\n        run: cp another.jar dist/${OUTPUT_NAME}\n      - name: " + UPLOAD)

    def test_other_jar_cannot_be_native_tested(self):
        self.mutate('--addon "dist/${OUTPUT_NAME}"', '--addon "build/libs/another.jar"')

    def test_native_errors_cannot_be_ignored(self):
        for bypass in ("        continue-on-error: true\n", "        if: false\n"):
            with self.subTest(bypass=bypass):
                self.mutate("      - name: " + NATIVE + "\n", "      - name: " + NATIVE + "\n" + bypass)

    def test_upload_cannot_run_after_native_failure(self):
        self.mutate("      - name: " + UPLOAD + "\n", "      - name: " + UPLOAD + "\n        if: always()\n")

    def test_snapshot_api_stub_cannot_replace_real_runtime(self):
        self.mutate('shadowJar -PprojectVersion="$CORE_VERSION"', 'shadowJar -PprojectVersion=ALBION-SNAPSHOT')

    def test_native_core_requires_source_identity(self):
        self.mutate('export SOURCE_COMMIT="$(git rev-parse HEAD)"', 'export SOURCE_COMMIT=master')

    def test_native_java21_floor_cannot_be_removed(self):
        self.mutate("java-version: '21'", "java-version: '25'")

    def test_native_gate_requires_rejection_tests(self):
        self.mutate("test_native_bootstrap_gate.py' -v", "test_missing_gate.py' -v")

    def test_runtime_download_helper_cannot_be_removed(self):
        self.mutate("source .deps/Slimefun-Legacy/scripts/runtime_download.sh", "echo downloader-skipped")

    def test_runtime_url_must_come_from_the_same_pin(self):
        self.mutate("from scripts.native_bootstrap_probe import PAPER_URL; print(PAPER_URL)", "print('https://example.invalid/latest.jar')")

    def test_downloaded_pinned_runtime_must_be_the_native_input(self):
        self.mutate('--server-jar "$RUNNER_TEMP/fastmachines-paper-1.21.11-132.jar"', '--server-jar /tmp/other.jar')


class NativeReceiptRejectionTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.core = {"sha256": "a" * 64, "bytes": 100}
        self.addon = {"sha256": "b" * 64, "bytes": 200}
        self.token = "a57b71f0-a9cd-4ace-8cf1-d51bdb426184"
        self.receipt = {
            "schema": "1", "result": "PASS", "mode": "positive", "boot": "1", "token": self.token,
            "pid": "1234", "java_major": "21", "runtime": "1.21.11-132-main (MC: 1.21.11)",
            "core_sha256": self.core["sha256"], "addon_sha256": self.addon["sha256"],
            "core_version": "4.1.83", "addon_version": "1.0.7", "addon_enabled": "true",
            "plugins": ",".join(sorted(probe.POSITIVE_PLUGINS)), "registered_items": "21",
            "kotlin_version": "2.4.10", "reflect_version": "2.4.10-release-1",
            "reflection_factory": "kotlin.reflect.jvm.internal.ReflectionFactoryImpl",
        }
        for key, artifact in (("stdlib", "kotlin-stdlib"), ("reflect", "kotlin-reflect")):
            path = probe.library_path(self.root, artifact)
            path.parent.mkdir(parents=True)
            path.write_bytes((artifact + " synthetic test bytes").encode())
            self.receipt.update({key + "_origin": str(path.resolve()), key + "_own_loader": "true",
                                 key + "_sha256": probe.identity(path)["sha256"]})

    def output(self, receipt=None):
        value = self.receipt if receipt is None else receipt
        marker = f"FM_BOOTSTRAP_PASS mode={value['mode']} boot={value['boot']} token={value['token']} pid={value['pid']}"
        prefix = probe.SUCCESS_LOG if value["mode"] == "positive" else probe.FAILURE_LOG + "\n" + probe.DISABLED_LOG
        return prefix + "\n[12:00:00 INFO]: [FastMachinesBootstrapProbe] " + marker + "\n"

    def validate(self, receipt=None, output=None, mode="positive"):
        value = self.receipt if receipt is None else receipt
        probe.validate_receipt(value, self.output(value) if output is None else output,
                               mode=mode, boot=1, token=self.token, server_root=self.root,
                               core=self.core, addon=self.addon, core_version="4.1.83", addon_version="1.0.7")

    def negative(self):
        value = {key: data for key, data in self.receipt.items()
                 if not key.startswith(("stdlib_", "reflect_")) and key not in ("kotlin_version", "reflection_factory")}
        value.update(mode="negative", addon_enabled="false", registered_items="0")
        return value

    def test_complete_positive_proof_is_accepted(self):
        self.validate()

    def test_missing_or_stale_receipts_fail(self):
        for field, wrong in (("result", "FAIL"), ("token", "stale"), ("boot", "2"), ("mode", "negative"),
                             ("core_sha256", "c" * 64), ("addon_sha256", "c" * 64), ("java_major", "25")):
            with self.subTest(field=field), self.assertRaises(RuntimeError):
                self.validate(dict(self.receipt, **{field: wrong}))
        with self.assertRaises(RuntimeError):
            self.validate({}, output="")

    def test_missing_or_duplicate_pass_marker_fails(self):
        for output in (probe.SUCCESS_LOG, self.output() + self.output(), self.output().replace("pid=1234", "pid=12345")):
            with self.subTest(output=output), self.assertRaises(RuntimeError):
                self.validate(output=output)

    def test_both_own_libraries_are_mandatory(self):
        for key in ("stdlib_origin", "reflect_origin", "stdlib_sha256", "reflect_sha256"):
            value = dict(self.receipt)
            del value[key]
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                self.validate(value)

    def test_shared_provider_and_wrong_library_origins_fail(self):
        for key, wrong in (("stdlib_own_loader", "false"), ("reflect_own_loader", "false"),
                           ("stdlib_origin", str(self.root / "core.jar")),
                           ("reflect_origin", str(self.root / "another-addon.jar")),
                           ("plugins", self.receipt["plugins"] + ",OtherKotlinAddon")):
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                self.validate(dict(self.receipt, **{key: wrong}))

    def test_wrong_runtime_versions_fail(self):
        for key in ("kotlin_version", "reflect_version", "addon_version", "core_version"):
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                self.validate(dict(self.receipt, **{key: "0.0.0"}))

    def test_changed_library_bytes_fail(self):
        probe.library_path(self.root, "kotlin-reflect").write_bytes(b"replaced library")
        with self.assertRaises(RuntimeError):
            self.validate()

    def test_successful_fallback_diagnostic_is_not_a_false_failure(self):
        self.validate(output="[FastMachines] Primary repository unavailable; trying official mirror.\n" + self.output())

    def test_positive_bootstrap_errors_fail(self):
        for message in probe.BOOTSTRAP_ERRORS:
            with self.subTest(message=message), self.assertRaises(RuntimeError):
                self.validate(output=self.output() + message)

    def test_complete_graceful_negative_proof_is_accepted(self):
        self.validate(self.negative(), mode="negative")

    def test_negative_requires_actual_enable_guard(self):
        value = self.negative()
        for output in (self.output(value).replace(probe.DISABLED_LOG, ""),
                       self.output(value) + probe.DISABLED_LOG, self.output(value) + probe.SUCCESS_LOG):
            with self.subTest(output=output), self.assertRaises(RuntimeError):
                self.validate(value, output=output, mode="negative")

    def test_missing_or_crashed_addon_is_not_graceful_negative_proof(self):
        value = self.negative()
        for key, wrong in (("plugins", "Slimefun," + probe.PROBE), ("addon_version", "unloaded"),
                           ("addon_enabled", "true"), ("registered_items", "1")):
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                self.validate(dict(value, **{key: wrong}), mode="negative")
        for message in probe.BOOTSTRAP_ERRORS[2:]:
            with self.subTest(message=message), self.assertRaises(RuntimeError):
                self.validate(value, output=self.output(value) + message, mode="negative")

    def test_negative_cannot_claim_loaded_kotlin(self):
        value = self.negative()
        value["stdlib_origin"] = self.receipt["stdlib_origin"]
        with self.assertRaises(RuntimeError):
            self.validate(value, mode="negative")

    def test_receipt_creation_without_flushed_marker_is_not_ready(self):
        path = self.root / "receipt.json"
        marker = "FM_BOOTSTRAP_PASS mode=positive boot=1 token=test pid=1234"
        self.assertFalse(probe.receipt_ready(path, marker, marker))
        path.write_text("{", encoding="utf-8")
        self.assertFalse(probe.receipt_ready(path, "", marker))
        self.assertFalse(probe.receipt_ready(path, marker + "5", marker))
        path.write_text("{}", encoding="utf-8")
        self.assertTrue(probe.receipt_ready(path, "[INFO]: " + marker, marker))

    def test_clean_shutdown_is_required(self):
        probe.validate_shutdown("Stopping server\nAll dimensions are saved", 0)
        for output, code in (("", 0), ("Stopping server", 0), ("Stopping server\nAll dimensions are saved", 1)):
            with self.subTest(output=output, code=code), self.assertRaises(RuntimeError):
                probe.validate_shutdown(output, code)


class NativeInputProvenanceTest(unittest.TestCase):
    def test_real_source_numeric_core_and_exact_addon_are_required(self):
        source = "a" * 40
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            core, addon = root / "core.jar", root / "addon.jar"
            with zipfile.ZipFile(addon, "w") as z:
                z.writestr("plugin.yml", "name: FastMachines\nversion: '1.0.7'\n")
            def write_core(version="4.1.83", commit=source):
                with zipfile.ZipFile(core, "w") as z:
                    z.writestr("git.properties", f"git.commit.id={commit}\ngit.source.commit={commit}\ngit.build.version={version}\n")
            write_core()
            probe.verify_input_metadata(core, addon, source, "4.1.83", "1.0.7")
            for version, commit in (("ALBION-SNAPSHOT", source), ("4.1.83", "b" * 40)):
                write_core(version, commit)
                with self.subTest(version=version, commit=commit), self.assertRaises(RuntimeError):
                    probe.verify_input_metadata(core, addon, source, "4.1.83", "1.0.7")
            write_core()
            with self.assertRaises(RuntimeError):
                probe.verify_input_metadata(core, addon, source, "4.1.83", "1.0.8")


class NativeRuntimeDownloadTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.destination = Path(self.temporary.name) / "paper.jar"
        self.payload = b"synthetic transport fixture; not a server"
        self.digest = hashlib.sha256(self.payload).hexdigest()

    def test_explicit_project_identity_and_exact_url(self):
        with patch.object(probe, "PAPER_SHA256", self.digest), \
                patch.object(probe.urllib.request, "urlopen", return_value=io.BytesIO(self.payload)) as download:
            probe.download_server(self.destination)
        request = download.call_args.args[0]
        self.assertEqual(request.full_url, probe.PAPER_URL)
        self.assertEqual(request.get_header("User-agent"), probe.DOWNLOAD_USER_AGENT)
        self.assertIn("https://github.com/wickidcow/SF_FastMachines", request.get_header("User-agent"))
        self.assertEqual(self.destination.read_bytes(), self.payload)

    def test_denied_or_missing_download_is_not_retried(self):
        for code in (401, 403, 404):
            failure = probe.urllib.error.HTTPError(probe.PAPER_URL, code, "denied", {}, None)
            with self.subTest(code=code), patch.object(probe.urllib.request, "urlopen", side_effect=failure) as download, \
                    patch.object(probe.time, "sleep") as sleep:
                with self.assertRaises(probe.urllib.error.HTTPError):
                    probe.download_server(self.destination)
                self.assertEqual(download.call_count, 1)
                sleep.assert_not_called()

    def test_hash_mismatch_never_retries_or_accepts_bytes(self):
        with patch.object(probe, "PAPER_SHA256", "0" * 64), \
                patch.object(probe.urllib.request, "urlopen", return_value=io.BytesIO(self.payload)) as download:
            with self.assertRaisesRegex(RuntimeError, "digest mismatch"):
                probe.download_server(self.destination)
            self.assertEqual(download.call_count, 1)

    def test_transient_retry_keeps_identical_url_and_identity(self):
        failure = probe.urllib.error.HTTPError(probe.PAPER_URL, 429, "limited", {}, None)
        with patch.object(probe, "PAPER_SHA256", self.digest), \
                patch.object(probe.urllib.request, "urlopen", side_effect=[failure, io.BytesIO(self.payload)]) as download, \
                patch.object(probe.time, "sleep") as sleep:
            probe.download_server(self.destination)
        self.assertEqual(download.call_count, 2)
        self.assertTrue(all(call.args[0].full_url == probe.PAPER_URL for call in download.call_args_list))
        self.assertTrue(all(call.args[0].get_header("User-agent") == probe.DOWNLOAD_USER_AGENT for call in download.call_args_list))
        sleep.assert_called_once_with(1)


if __name__ == "__main__":
    unittest.main()
