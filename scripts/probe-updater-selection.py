#!/usr/bin/env python3
"""Probe logika pemilihan rilis updater Android (UpdateManager.kt).

Sejak WaveList Desktop rilis dari repo yang sama dengan tag
`desktop-vX.Y.Z`, updater Android membaca daftar rilis
(`releases?per_page=20`) dan harus memilih rilis Android `vX.Y.Z`
tertinggi yang punya APK cocok — bukan rilis terbaru apa pun.

Probe ini mengekstrak wilayah murni UpdateManager.kt di antara penanda
PROBE-EXTRACT-START/END apa adanya (bukan salinan), membangkitkan
program Kotlin kecil dari fixture JSON di bawah, mengompilasinya, dan
menjalankan asersinya. Jadi yang teruji adalah kode produksi persis.

Butuh: kotlinc di PATH, ATAU java + kotlin-compiler-embeddable.jar &
kotlin-stdlib.jar (dicari di cache Gradle ~/.gradle, atau lewat env
KOTLIN_COMPILER_JAR / KOTLIN_STDLIB_JAR).

Jalankan: python3 scripts/probe-updater-selection.py
"""

import glob
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCE = os.path.join(
    REPO, "app/src/main/java/com/ilwanlabs/wavelist/UpdateManager.kt"
)
DL = "https://github.com/iluser/WaveList/releases/download"


def asset(tag, name, size=1_000_000):
    return {
        "name": name,
        "browser_download_url": f"{DL}/{tag}/{name}",
        "size": size,
        "digest": "sha256:" + "0" * 64,
    }


def release(tag, assets, draft=False, prerelease=False):
    return {
        "tag_name": tag,
        "name": f"WaveList {tag}",
        "body": "## What's new\n- fixture",
        "html_url": f"https://github.com/iluser/WaveList/releases/tag/{tag}",
        "draft": draft,
        "prerelease": prerelease,
        "assets": assets,
    }


DESKTOP_V010 = release(
    "desktop-v0.1.0",
    [
        asset("desktop-v0.1.0", "WaveList-Desktop-0.1.0-linux-x64.AppImage"),
        asset("desktop-v0.1.0", "WaveList-Desktop-0.1.0-windows-x64-setup.exe"),
    ],
)
ANDROID_V072 = release(
    "v0.7.2",
    [
        asset("v0.7.2", "WaveList-v0.7.2-arm64.apk"),
        asset("v0.7.2", "WaveList-v0.7.2-armeabi-v7a.apk"),
    ],
)

# (nama kasus, fixture daftar rilis seperti jawaban API GitHub,
#  ABI perangkat, tag terpilih yang diharapkan, nama asset diharapkan)
CASES = [
    (
        "rilis desktop terbaru tanpa APK tidak menutupi Android v0.7.2",
        [DESKTOP_V010, ANDROID_V072],
        ["arm64-v8a"],
        "v0.7.2",
        "WaveList-v0.7.2-arm64.apk",
    ),
    (
        "perangkat armeabi-v7a mendapat APK armeabi-v7a",
        [DESKTOP_V010, ANDROID_V072],
        ["armeabi-v7a"],
        "v0.7.2",
        "WaveList-v0.7.2-armeabi-v7a.apk",
    ),
    (
        "draft dan prerelease lebih tinggi dilewati",
        [
            release("v0.9.0", [asset("v0.9.0", "WaveList-v0.9.0-arm64.apk")], draft=True),
            release("v0.8.0", [asset("v0.8.0", "WaveList-v0.8.0-arm64.apk")], prerelease=True),
            ANDROID_V072,
        ],
        ["arm64-v8a"],
        "v0.7.2",
        "WaveList-v0.7.2-arm64.apk",
    ),
    (
        "semver numerik: v0.7.10 mengalahkan v0.7.2 walau urutan daftar terbalik",
        [
            ANDROID_V072,
            release("v0.7.10", [asset("v0.7.10", "WaveList-v0.7.10-arm64.apk")]),
        ],
        ["arm64-v8a"],
        "v0.7.10",
        "WaveList-v0.7.10-arm64.apk",
    ),
    (
        "rilis Android tanpa APK dilewati ke versi di bawahnya",
        [
            release("v0.8.0", [asset("v0.8.0", "notes.txt")]),
            ANDROID_V072,
        ],
        ["arm64-v8a"],
        "v0.7.2",
        "WaveList-v0.7.2-arm64.apk",
    ),
    (
        "APK dari URL luar repo resmi ditolak",
        [
            release(
                "v0.8.0",
                [
                    {
                        "name": "WaveList-v0.8.0-arm64.apk",
                        "browser_download_url": "https://example.com/WaveList-v0.8.0-arm64.apk",
                        "size": 1_000_000,
                        "digest": None,
                    }
                ],
            ),
            ANDROID_V072,
        ],
        ["arm64-v8a"],
        "v0.7.2",
        "WaveList-v0.7.2-arm64.apk",
    ),
    (
        "hanya rilis desktop -> tidak ada pembaruan Android",
        [DESKTOP_V010],
        ["arm64-v8a"],
        None,
        None,
    ),
]


def kotlin_string(value):
    if value is None:
        return "null"
    # JSON string literal valid sebagai Kotlin string, kecuali '$'
    # yang di Kotlin memulai template.
    return json.dumps(value).replace("$", "\\$")


def kotlin_release(rel, abis):
    assets = ",\n            ".join(
        "UpdateAsset(name = %s, url = %s, sizeBytes = %dL, digest = %s)"
        % (
            kotlin_string(a["name"]),
            kotlin_string(a["browser_download_url"]),
            a["size"],
            kotlin_string(a.get("digest")),
        )
        for a in rel["assets"]
    )
    return (
        "parseReleaseInfo(\n"
        f"            tag = {kotlin_string(rel['tag_name'])},\n"
        f"            draft = {str(rel['draft']).lower()},\n"
        f"            prerelease = {str(rel['prerelease']).lower()},\n"
        f"            title = {kotlin_string(rel['name'])},\n"
        f"            body = {kotlin_string(rel['body'])},\n"
        f"            htmlUrl = {kotlin_string(rel['html_url'])},\n"
        f"            assets = listOf({assets}),\n"
        "            supportedAbis = listOf(%s),\n"
        "        )" % ", ".join(kotlin_string(a) for a in abis)
    )


def build_probe_source():
    text = open(SOURCE, encoding="utf-8").read()
    match = re.search(
        r"// === PROBE-EXTRACT-START ===\n(.*?)// === PROBE-EXTRACT-END ===",
        text,
        re.DOTALL,
    )
    if not match:
        sys.exit("Penanda PROBE-EXTRACT tidak ditemukan di UpdateManager.kt")
    pure = match.group(1)

    checks = []
    for index, (name, releases, abis, want_tag, want_asset) in enumerate(CASES):
        candidates = ",\n        ".join(kotlin_release(r, abis) for r in releases)
        checks.append(
            f"""
    run {{
        val candidates = listOfNotNull(
        {candidates}
        )
        val selected = selectAndroidUpdate(candidates)
        checkCase({index + 1}, {kotlin_string(name)}, selected,
            {kotlin_string(want_tag)}, {kotlin_string(want_asset)})
    }}"""
        )

    return f"""import java.io.File

{pure}

private var failures = 0

private fun checkCase(
    number: Int,
    name: String,
    selected: UpdateInfo?,
    wantTag: String?,
    wantAsset: String?,
) {{
    val ok = selected?.tag == wantTag && selected?.asset?.name == wantAsset
    if (ok) {{
        println("PASS #$number $name -> tag=${{selected?.tag}} asset=${{selected?.asset?.name}}")
    }} else {{
        failures++
        println("FAIL #$number $name -> tag=${{selected?.tag}} asset=${{selected?.asset?.name}} " +
            "(diharapkan tag=$wantTag asset=$wantAsset)")
    }}
}}

fun main() {{
{''.join(checks)}
    if (failures > 0) {{
        println("PROBE GAGAL: $failures kasus")
        kotlin.system.exitProcess(1)
    }}
    println("PROBE LULUS: {len(CASES)} kasus pemilihan rilis updater")
}}
"""


def find_jar(env_name, pattern):
    env = os.environ.get(env_name)
    if env:
        return env
    hits = sorted(glob.glob(os.path.expanduser(pattern)))
    return hits[-1] if hits else None


def main():
    source = build_probe_source()
    with tempfile.TemporaryDirectory(prefix="wavelist-updater-probe-") as tmp:
        probe_kt = os.path.join(tmp, "Probe.kt")
        with open(probe_kt, "w", encoding="utf-8") as fh:
            fh.write(source)
        out_dir = os.path.join(tmp, "out")
        os.makedirs(out_dir)

        kotlinc = shutil.which("kotlinc")
        if kotlinc:
            subprocess.run(
                [kotlinc, probe_kt, "-include-runtime", "-d",
                 os.path.join(tmp, "probe.jar")],
                check=True,
            )
            run_cmd = ["java", "-jar", os.path.join(tmp, "probe.jar")]
        else:
            compiler = find_jar(
                "KOTLIN_COMPILER_JAR",
                "~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/"
                "kotlin-compiler-embeddable/*/*/kotlin-compiler-embeddable-*.jar",
            )
            stdlib = find_jar(
                "KOTLIN_STDLIB_JAR",
                "~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/"
                "kotlin-stdlib/*/*/kotlin-stdlib-*.jar",
            )
            if not compiler or not stdlib or not shutil.which("java"):
                sys.exit(
                    "Butuh kotlinc, atau java + kotlin-compiler-embeddable.jar "
                    "dan kotlin-stdlib.jar (cache Gradle / env "
                    "KOTLIN_COMPILER_JAR & KOTLIN_STDLIB_JAR)."
                )
            # Compiler embeddable juga butuh coroutines + annotations
            # di classpath JVM-nya sendiri (ada di cache Gradle).
            compiler_cp = [compiler, stdlib]
            for pattern in (
                "~/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlinx/"
                "kotlinx-coroutines-core-jvm/*/*/kotlinx-coroutines-core-jvm-*.jar",
                "~/.gradle/caches/modules-2/files-2.1/org.jetbrains/"
                "annotations/*/*/annotations-*.jar",
                "~/.gradle/caches/modules-2/files-2.1/org.jetbrains.intellij.deps/"
                "trove4j/*/*/trove4j-*.jar",
            ):
                jar = find_jar("", pattern)
                if jar:
                    compiler_cp.append(jar)
            subprocess.run(
                ["java", "-cp", os.pathsep.join(compiler_cp),
                 "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                 "-no-stdlib", "-no-reflect",
                 "-cp", stdlib, "-d", out_dir, probe_kt],
                check=True,
            )
            run_cmd = ["java", "-cp", out_dir + os.pathsep + stdlib, "ProbeKt"]

        result = subprocess.run(run_cmd)
        sys.exit(result.returncode)


if __name__ == "__main__":
    main()
