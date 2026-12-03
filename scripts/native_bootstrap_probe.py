#!/usr/bin/env python3
"""Exercise the staged FastMachines JAR in fresh, isolated Paper 1.21.11 JVMs.

The two positive boots retain the same disposable server and library cache. A
separate cold server with an explicit failing repository proves startup fails
closed. No gameplay, production server directory, or published asset is changed.
"""
import argparse
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import threading
import time
import urllib.error
import urllib.request
import uuid
import zipfile


PAPER_URL = "https://fill-data.papermc.io/v1/objects/5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba/paper-1.21.11-132.jar"
PAPER_SHA256 = "5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba"
DOWNLOAD_USER_AGENT = "FastMachines-Native-Validation/1.0 (https://github.com/wickidcow/SF_FastMachines)"
KOTLIN_VERSION = "2.4.10"
SUCCESS_LOG = "[FastMachines] Loaded all required libraries."
FAILURE_LOG = "Required Kotlin libraries could not be loaded; FastMachines will remain disabled."
DISABLED_LOG = "FastMachines is disabled because its required Kotlin libraries are unavailable."
PROBE = "FastMachinesBootstrapProbe"
POSITIVE_PLUGINS = {"Slimefun", "FastMachines", PROBE}
BOOTSTRAP_ERRORS = (
    FAILURE_LOG,
    DISABLED_LOG,
    "Error occurred while enabling FastMachines",
    "Error occurred while loading FastMachines",
    "Error initializing plugin 'FastMachines'",
    "ExceptionInInitializerError",
    "NoClassDefFoundError: kotlin/",
    "ClassNotFoundException: kotlin.",
)


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def identity(path):
    data = Path(path).read_bytes()
    require(bool(data), "Empty native input: " + str(path))
    return {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}


def library_path(root, artifact):
    return root / "libraries/org/jetbrains/kotlin" / artifact / KOTLIN_VERSION / f"{artifact}-{KOTLIN_VERSION}.jar"


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def receipt_ready(path, output, marker):
    # The Java probe writes the entire JSON before logging this exact line.
    # File creation alone can race its write and the asynchronous console flush.
    return path.is_file() and any(line.endswith(marker) for line in output.splitlines())


def verify_input_metadata(core, addon, core_source, core_version, addon_version):
    require(re.fullmatch(r"[0-9a-f]{40}", core_source), "Core source must be a full immutable SHA")
    require(re.fullmatch(r"\d+(?:\.\d+)+", core_version), "Native core must use its numeric real version")
    with zipfile.ZipFile(core) as archive:
        properties = dict(line.split("=", 1) for line in archive.read("git.properties").decode().splitlines()
                          if "=" in line and not line.startswith("#"))
        require(properties.get("git.source.commit") == properties.get("git.commit.id") == core_source,
                "Native core does not contain the exact checked-out source")
        require(properties.get("git.build.version") == core_version,
                "Native core must not be the ALBION-SNAPSHOT API stub")
    with zipfile.ZipFile(addon) as archive:
        descriptor = archive.read("plugin.yml").decode()
        require(re.search(r"(?m)^name:\s*FastMachines\s*$", descriptor), "Wrong staged addon identity")
        match = re.search(r"(?m)^version:\s*['\"]?([^\s'\"]+)", descriptor)
        require(match and match.group(1) == addon_version, "Wrong staged addon version")


def validate_receipt(receipt, output, *, mode, boot, token, server_root, core, addon, core_version, addon_version):
    """Reject stale, shared-provider, partial, or wrong-boot native proof."""
    require(isinstance(receipt, dict), "Missing native receipt object")
    require(receipt.get("schema") == "1" and receipt.get("result") == "PASS", "Missing native PASS")
    require((receipt.get("mode"), receipt.get("boot"), receipt.get("token")) == (mode, str(boot), token),
            "Stale or wrong-boot native receipt")
    require(re.fullmatch(r"[1-9][0-9]*", receipt.get("pid", "")), "Missing native JVM identity")
    require(receipt.get("java_major") == "21", "Native runtime must be Java 21")
    require("1.21.11-132" in receipt.get("runtime", ""), "Native runtime is not pinned Paper build 132")
    require(receipt.get("core_sha256") == core["sha256"] and receipt.get("addon_sha256") == addon["sha256"],
            "Native receipt does not identify the exact staged JARs")
    require(receipt.get("core_version") == core_version, "Native core version mismatch")
    plugins = set(receipt.get("plugins", "").split(","))
    marker = f"FM_BOOTSTRAP_PASS mode={mode} boot={boot} token={token} pid={receipt['pid']}"
    require(sum(line.endswith(marker) for line in output.splitlines()) == 1 and "FM_BOOTSTRAP_FAIL" not in output,
            "Missing/duplicate native proof marker")
    require(re.fullmatch(r"[0-9]+", receipt.get("registered_items", "")), "Missing addon registration count")
    if mode == "positive":
        require(plugins == POSITIVE_PLUGINS, "A foreign addon could mask missing Kotlin libraries")
        require(receipt.get("addon_enabled") == "true" and receipt.get("addon_version") == addon_version,
                "FastMachines did not enable at the tested version")
        require(int(receipt["registered_items"]) > 0, "FastMachines enabled without registering items")
        require(output.count(SUCCESS_LOG) == 1, "FastMachines did not load both requested libraries exactly once")
        require(not any(marker in output for marker in BOOTSTRAP_ERRORS), "FastMachines bootstrap failed")
        require(receipt.get("kotlin_version") == KOTLIN_VERSION, "Wrong Kotlin stdlib runtime version")
        for key, artifact in (("stdlib", "kotlin-stdlib"), ("reflect", "kotlin-reflect")):
            expected = library_path(server_root, artifact).resolve()
            require(receipt.get(key + "_origin") == str(expected), "Kotlin class came from another runtime JAR")
            require(receipt.get(key + "_own_loader") == "true", "Kotlin class came from a shared/parent provider")
            require(re.fullmatch(r"[0-9a-f]{64}", receipt.get(key + "_sha256", "")), "Missing Kotlin library digest")
            require(identity(expected)["sha256"] == receipt[key + "_sha256"], "Loaded library bytes changed")
        require(re.fullmatch(r"2\.4\.10(?:[-+].*)?", receipt.get("reflect_version", "")),
                "Wrong kotlin-reflect implementation version")
        require(receipt.get("reflection_factory") == "kotlin.reflect.jvm.internal.ReflectionFactoryImpl",
                "Full Kotlin reflection implementation was not instantiated")
    elif mode == "negative":
        require(plugins == POSITIVE_PLUGINS and receipt.get("addon_version") == addon_version,
                "Negative proof requires the actual staged addon to remain present")
        require(receipt.get("addon_enabled") == "false" and receipt["registered_items"] == "0",
                "Missing Kotlin libraries allowed partial addon startup")
        require(output.count(FAILURE_LOG) == 1 and output.count(DISABLED_LOG) == 1 and SUCCESS_LOG not in output,
                "Explicit failing repository did not reach the graceful enable guard")
        require(not any(marker in output for marker in BOOTSTRAP_ERRORS[2:]),
                "Negative startup crashed instead of reaching the enable guard")
        require(not any(key.startswith(("stdlib_", "reflect_")) for key in receipt), "Negative fixture claimed a loaded library")
    else:
        raise RuntimeError("Unknown native proof mode")


def validate_shutdown(output, code):
    require(code == 0 and "Stopping server" in output and "All dimensions are saved" in output,
            "Native server did not shut down cleanly")


def download_server(path):
    request = urllib.request.Request(PAPER_URL, headers={"User-Agent": DOWNLOAD_USER_AGENT})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=45) as response:
                path.write_bytes(response.read())
            require(identity(path)["sha256"] == PAPER_SHA256, "Pinned Paper server digest mismatch")
            return
        except urllib.error.HTTPError as failure:
            # Never repeat a denied/missing request, change the pin, or weaken TLS.
            if failure.code not in {429, 500, 502, 503, 504} or attempt == 3:
                raise
            time.sleep(attempt + 1)
        except (urllib.error.URLError, TimeoutError):
            if attempt == 3:
                raise
            time.sleep(attempt + 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("addon", "core", "java-home", "work-dir"):
        parser.add_argument("--" + name, required=True, type=Path)
    for name in ("addon-source", "core-source", "addon-version", "core-version"):
        parser.add_argument("--" + name, required=True)
    parser.add_argument("--server-jar", type=Path, help="Optional local copy; the official pinned SHA remains mandatory")
    args = parser.parse_args()
    require(re.fullmatch(r"[0-9a-f]{40}", args.addon_source), "Addon source must be a full immutable SHA")
    root = args.work_dir.resolve()
    root.mkdir(parents=True, exist_ok=False)  # Never reuse or replace a server/world directory.
    java_home = args.java_home.resolve()
    java = java_home / "bin/java"
    java_version = subprocess.run([str(java), "-version"], text=True, capture_output=True, check=True).stderr
    require(re.search(r'version "21(?:\.|\")', java_version), "Native gate must execute on Java 21")
    addon, core = args.addon.resolve(), args.core.resolve()
    verify_input_metadata(core, addon, args.core_source, args.core_version, args.addon_version)
    inputs = {"source": args.addon_source, "core_source": args.core_source,
              "addon_version": args.addon_version, "core_version": args.core_version,
              "addon": identity(addon), "core": identity(core),
              "server": {"url": PAPER_URL, "sha256": PAPER_SHA256}, "runtime_java": java_version.strip()}
    write_json(root / "inputs.json", inputs)
    summary = {"schema": 1, "status": "FAIL", "inputs": inputs, "boots": []}
    processes = []
    try:
        template = root / "server-template"
        template.mkdir()
        if args.server_jar:
            shutil.copy2(args.server_jar.resolve(), template / "server.jar")
        else:
            download_server(template / "server.jar")
        require(identity(template / "server.jar")["sha256"] == PAPER_SHA256, "Wrong pinned Paper bytes")
        with (root / "paper-bootstrap.log").open("w", encoding="utf-8") as log:
            subprocess.run([str(java), "-jar", "server.jar", "--version"], cwd=template,
                           stdout=log, stderr=subprocess.STDOUT, check=True, timeout=240)
        for artifact in ("kotlin-stdlib", "kotlin-reflect"):
            require(not library_path(template, artifact).exists(), "Paper template already supplies the test Kotlin version")
        classes = root / "probe-classes"
        classes.mkdir()
        repo = Path(__file__).resolve().parents[1]
        classpath = [str(core)] + [str(path) for path in sorted((template / "libraries").rglob("*.jar"))]
        compiler = [str(java_home / "bin/javac")]
        if not Path(compiler[0]).is_file():
            compiler = [str(java), "-m", "jdk.compiler/com.sun.tools.javac.Main"]
        with (root / "probe-compile.log").open("w", encoding="utf-8") as log:
            subprocess.run([*compiler, "--release", "21", "-cp", os.pathsep.join(classpath), "-d", str(classes),
                            str(repo / "scripts/native-bootstrap-fixture/BootstrapProbe.java")],
                           stdout=log, stderr=subprocess.STDOUT, check=True, timeout=90)
        probe_jar = root / (PROBE + ".jar")
        with zipfile.ZipFile(probe_jar, "w", zipfile.ZIP_DEFLATED) as archive:
            for path in sorted(classes.rglob("*.class")):
                archive.write(path, path.relative_to(classes).as_posix())
            archive.write(repo / "scripts/native-bootstrap-fixture/plugin.yml", "plugin.yml")
        inputs["probe"] = identity(probe_jar)
        inputs["probe_source_sha256"] = identity(repo / "scripts/native-bootstrap-fixture/BootstrapProbe.java")["sha256"]
        write_json(root / "inputs.json", inputs)

        def create_server(name):
            server = root / name
            server.mkdir()
            shutil.copy2(template / "server.jar", server / "server.jar")
            for folder in ("libraries", "cache", "versions"):
                if (template / folder).is_dir():
                    shutil.copytree(template / folder, server / folder)
            (server / "plugins/Slimefun").mkdir(parents=True)
            (server / "plugins/FastMachines").mkdir()
            shutil.copy2(core, server / "plugins/Slimefun.jar")
            shutil.copy2(addon, server / "plugins/FastMachines.jar")
            shutil.copy2(probe_jar, server / "plugins" / probe_jar.name)
            shutil.copy2(repo / "src/main/resources/config.yml", server / "plugins/FastMachines/config.yml")
            (server / "plugins/Slimefun/config.yml").write_text(
                "options:\n  auto-update: false\nstability:\n  item-doctor:\n    enabled: false\n", encoding="utf-8")
            (server / "eula.txt").write_text("eula=true\n", encoding="utf-8")
            (server / "server.properties").write_text(
                "online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\nlevel-name=bootstrap-world\n"
                "level-type=minecraft:flat\nlevel-seed=1\ngenerate-structures=false\nview-distance=2\n"
                "simulation-distance=2\nmax-players=1\nspawn-protection=0\npause-when-empty-seconds=-1\n"
                "enable-query=false\nenable-rcon=false\n", encoding="utf-8")
            (server / "bukkit.yml").write_text("settings:\n  allow-end: false\n", encoding="utf-8")
            return server

        positive, negative = create_server("positive"), create_server("negative")
        token = str(uuid.uuid4())

        def boot(server, mode, number, repository=None):
            logfile = root / f"{mode}-{number}.console.log"
            jvm = [str(java), "-Xms256M", "-Xmx768M", "-Dterminal.jline=false", "-Dterminal.ansi=false"]
            if repository is not None:
                jvm.append("-DcentralRepository=" + repository)
            with logfile.open("w", encoding="utf-8") as log:
                process = subprocess.Popen([*jvm, "-jar", "server.jar", "--nogui"], cwd=server,
                                           stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT, text=True)
                processes.append(process)

                def wait_for(predicate, timeout):
                    deadline = time.monotonic() + timeout
                    while not predicate():
                        require(process.poll() is None, "Native JVM exited before completing proof")
                        require("FM_BOOTSTRAP_FAIL" not in logfile.read_text(errors="replace"), "Native probe assertion failed")
                        require(time.monotonic() < deadline, "Native bootstrap proof timed out")
                        time.sleep(0.25)

                wait_for(lambda: "Done (" in logfile.read_text(errors="replace"), 300)
                # Allow the ordinary post-setup task to finish before checking registrations.
                time.sleep(3)
                process.stdin.write(f"fmbootstrap {mode} {number} {token}\n")
                process.stdin.flush()
                receipt_path = server / "plugins" / PROBE / f"{mode}-{number}.json"
                pass_prefix = f"FM_BOOTSTRAP_PASS mode={mode} boot={number} token={token} pid={process.pid}"
                wait_for(lambda: receipt_ready(receipt_path, logfile.read_text(errors="replace"), pass_prefix), 45)
                receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
                require(receipt.get("pid") == str(process.pid), "Native receipt came from another JVM")
                validate_receipt(receipt, logfile.read_text(errors="replace"), mode=mode, boot=number,
                                 token=token, server_root=server, core=inputs["core"], addon=inputs["addon"],
                                 core_version=args.core_version, addon_version=args.addon_version)
                process.stdin.write("stop\n")
                process.stdin.flush()
                code = process.wait(timeout=90)
            output = logfile.read_text(errors="replace")
            validate_receipt(receipt, output, mode=mode, boot=number, token=token, server_root=server,
                             core=inputs["core"], addon=inputs["addon"], core_version=args.core_version,
                             addon_version=args.addon_version)
            validate_shutdown(output, code)
            require(identity(server / "plugins/FastMachines.jar") == inputs["addon"], "Native run rewrote staged addon bytes")
            require(identity(server / "plugins/Slimefun.jar") == inputs["core"], "Native run rewrote core bytes")
            write_json(root / f"{mode}-{number}.json", receipt)
            result = {"mode": mode, "boot": number, "pid": int(receipt["pid"]), "receipt": receipt,
                      "receipt_sha256": identity(receipt_path)["sha256"], "console": identity(logfile), "shutdown": "PASS"}
            summary["boots"].append(result)
            print(f"Native FastMachines {mode} boot {number}: PASS", flush=True)
            return receipt

        first = boot(positive, "positive", 1)
        second = boot(positive, "positive", 2)
        require(first["pid"] != second["pid"], "Restart proof reused one JVM")
        for key in ("stdlib_sha256", "reflect_sha256", "registered_items"):
            require(first[key] == second[key], "Restart changed loaded libraries or registered item count")

        requests = []

        class RejectRepository(BaseHTTPRequestHandler):
            def do_GET(self):
                requests.append(self.path)
                self.send_response(404)
                self.send_header("Content-Length", "0")
                self.end_headers()

            def log_message(self, *_):
                pass

        with ThreadingHTTPServer(("127.0.0.1", 0), RejectRepository) as repository:
            thread = threading.Thread(target=repository.serve_forever, daemon=True)
            thread.start()
            try:
                boot(negative, "negative", 1, f"http://127.0.0.1:{repository.server_port}/")
            finally:
                repository.shutdown()
                thread.join(timeout=5)
                write_json(root / "negative-repository-requests.json", requests)
        require(bool(requests), "Negative startup did not request its explicit repository")
        for artifact in ("kotlin-stdlib", "kotlin-reflect"):
            require(not library_path(negative, artifact).exists(), "Negative fixture silently acquired a Kotlin library")
        require(identity(addon) == inputs["addon"] and identity(core) == inputs["core"], "Staged release inputs changed")
        summary["status"] = "PASS"
        print("FAST_MACHINES_NATIVE_BOOTSTRAP_PASS exact staged JAR; two positive JVMs and fail-closed cold startup", flush=True)
    except Exception as failure:
        summary["failure"] = str(failure)
        raise
    finally:
        for process in processes:
            if process.poll() is None:
                try:
                    process.stdin.write("stop\n")
                    process.stdin.flush()
                    process.wait(timeout=30)
                except (BrokenPipeError, OSError, subprocess.TimeoutExpired):
                    process.kill()
                    process.wait(timeout=10)
        write_json(root / "evidence.json", summary)


if __name__ == "__main__":
    main()
