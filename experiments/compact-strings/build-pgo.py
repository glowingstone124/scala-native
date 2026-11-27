"""Build the Darwin PGO variant from an existing full-LTO sjsonnet native directory."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess


def train(executable, work):
    programs = {
        "service": '{ service: { name: "catalog", ports: [8000, 8001], enabled: true }, message: "café" }',
        "functional": 'local r = std.range(1,160); {evens: [x for x in r if x % 2 == 0], total: std.foldl(function(a,b) a+b,r,0)}',
        "objects": 'local base = {host: "endpoint", v: 2}; [base + {port: 8000+i, id: std.toString(i)} for i in std.range(0,40)]',
        "importing": 'local a = import "train-data.json"; {count: std.length(a), entries: [item + {ok: true} for item in a]}',
    }
    records = [{"name": f"pod-{i}", "labels": {"tier": "web", "region": "west"}, "values": [1, 2, 3]}
               for i in range(60)]
    (work / "train-data.json").write_text(json.dumps(records))
    profiles = []
    for name, source in programs.items():
        path = work / (name + ".jsonnet")
        path.write_text(source + "\n")
        for i in range(3):
            profile = work / f"{name}-{i}.profraw"
            profile.unlink(missing_ok=True)
            env = {**os.environ, "LLVM_PROFILE_FILE": str(profile)}
            subprocess.run([executable, path], env=env, stdout=subprocess.DEVNULL, check=True)
            profiles.append(profile)
    return profiles


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--native", type=Path, required=True, help="directory containing llvmLinkInfo")
    parser.add_argument("--work", type=Path, required=True, help="scratch directory for objects and profiles")
    parser.add_argument("--libcrypto", type=Path, required=True, help="path to Darwin libcrypto.a")
    parser.add_argument("--output", type=Path, required=True, help="destination for the stripped executable")
    args = parser.parse_args()
    native = args.native.resolve(strict=True)
    work = args.work.resolve()
    work.mkdir(parents=True, exist_ok=True)
    link_args = shlex.split((native / "llvmLinkInfo").read_text())
    link_args.remove("-rdynamic")
    link_args[link_args.index("-lcrypto")] = str(args.libcrypto.resolve(strict=True))
    link_args.extend(["-Wl,-dead_strip", "-Wl,-exported_symbol,_main"])
    modules = [arg for arg in link_args if "/generated/" in arg and arg.endswith(".ll.o")]
    if not modules:
        parser.error("llvmLinkInfo contains no generated LLVM modules")

    def link(stage, compile_flags, link_flags):
        directory = work / stage
        directory.mkdir(exist_ok=True)

        def compile_module(original):
            obj = Path(original)
            target = directory / obj.name
            subprocess.run([
                "/usr/bin/clang", "-c", "-O3", "-fvisibility=hidden", "-fomit-frame-pointer",
                "-Wno-override-module", "-flto=full", *compile_flags, obj.with_suffix(""), "-o", target,
            ], cwd=native, check=True)
            return original, str(target)

        with ThreadPoolExecutor(max_workers=5) as pool:
            replacements = dict(pool.map(compile_module, modules))
        flags = [replacements.get(arg, arg) for arg in link_args]
        executable = directory / "sjsonnet"
        flags[flags.index("-o") + 1] = str(executable)
        subprocess.run(["/usr/bin/clang++", *flags, *link_flags], cwd=native, check=True)
        return executable

    instrument_flags = ["-fprofile-generate", "-ftemporal-profile"]
    instrumented = link("instrumented", instrument_flags, instrument_flags)
    profiles = train(instrumented, work)
    merged = work / "merged.profdata"
    subprocess.run(["xcrun", "llvm-profdata", "merge", "-o", merged, *profiles], check=True)
    order = work / "order.txt"
    subprocess.run(["xcrun", "llvm-profdata", "order", "--output", order, merged], check=True)
    darwin_order = work / "order.darwin"
    # Mach-O prefixes external symbols with an underscore.
    darwin_order.write_text("".join("_" + name + "\n" for name in order.read_text().splitlines() if name))
    profile = "-fprofile-use=" + str(merged)
    executable = link("optimized", [profile], [profile, "-Wl,-order_file," + str(darwin_order)])
    shutil.copy2(executable, args.output)
    subprocess.run(["/usr/bin/strip", args.output], check=True)


if __name__ == "__main__":
    main()
