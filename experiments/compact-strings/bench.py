"""Measure fresh CLI processes on the sjsonnet and jrsonnet fixtures."""

import argparse
from collections import defaultdict
import hashlib
import json
import os
from pathlib import Path
import random
import statistics
import subprocess
import time


def fixtures(resources, realworld):
    vendor = realworld / "vendor"
    cases = {
        "kube-prometheus": ["-J", vendor, realworld / "entry-kube-prometheus.jsonnet"],
        # Expose the same std.thisFile paths to engines that resolve symlinks differently.
        "graalvm-ci": ["-J", vendor / "github.com" / "oracle" / "graal",
                      realworld / "entry-graalvm.jsonnet"],
    }
    # Preserve the order used by the recorded runs before adding the other files.
    for suite, names in (
        ("cpp_suite", ("realistic1", "realistic2", "bench.02")),
        ("go_suite", ("substr", "escapeStringJson", "lstripChars", "base64", "comparison")),
    ):
        for name in names:
            cases[name] = [resources / suite / (name + ".jsonnet")]
    for suite in ("cpp_suite", "go_suite"):
        for path in sorted((resources / suite).glob("*.jsonnet")):
            cases.setdefault(path.stem, [path])
    return cases


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--resources", required=True, type=Path, help="sjsonnet bench/resources")
    parser.add_argument("--realworld", required=True, type=Path, help="entry files and vendor/")
    parser.add_argument("--source", required=True, type=Path, help="sjsonnet reference executable")
    parser.add_argument("--jrsonnet", required=True, type=Path)
    parser.add_argument("--candidate", action="append", default=[], metavar="LABEL=EXE")
    parser.add_argument("--initial-heap", action="append", default=[], metavar="LABEL=SIZE",
                        help="set GC_INITIAL_HEAP_SIZE for an engine (repeatable)")
    parser.add_argument("--case", action="append", help="run only the named fixture (repeatable)")
    parser.add_argument("--seed", type=int, default=5291)
    parser.add_argument("--rounds", type=int, default=15)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.rounds < 1:
        parser.error("--rounds must be positive")
    engines = {"sjsonnet": args.source.resolve(strict=True), "jrsonnet": args.jrsonnet.resolve(strict=True)}
    for candidate in args.candidate:
        label, separator, path = candidate.partition("=")
        if not separator or not label or not path or label in engines:
            parser.error(f"expected a unique LABEL=EXE, got {candidate!r}")
        engines[label] = Path(path).resolve(strict=True)
    cases = fixtures(args.resources, args.realworld)
    env = {key: value for key, value in os.environ.items() if not key.startswith("GC_")}
    initial_heaps = {}
    for initial_heap in args.initial_heap:
        label, separator, size = initial_heap.partition("=")
        if not separator or label not in engines or not size or label in initial_heaps:
            parser.error(f"expected an engine and one heap size as LABEL=SIZE, got {initial_heap!r}")
        initial_heaps[label] = size
    engine_envs = {label: env | {"GC_INITIAL_HEAP_SIZE": size} for label, size in initial_heaps.items()}
    rng = random.Random(args.seed)
    report = {}
    for case in args.case or cases:
        if case not in cases:
            parser.error(f"unknown fixture {case!r}")

        def invoke(label, capture=False):
            flags = ["--max-stack", "50000"] if (label, case) == ("jrsonnet", "bench.07") else []
            command = [engines[label], *flags, *cases[case]]
            start = time.perf_counter_ns()
            result = subprocess.run(
                command, env=engine_envs.get(label, env), timeout=30, stderr=subprocess.PIPE,
                stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
            )
            elapsed_ms = (time.perf_counter_ns() - start) / 1e6
            if result.returncode:
                message = result.stderr.decode(errors="replace")
                raise SystemExit(f"{case} / {label} exited with {result.returncode}\n{message}")
            return elapsed_ms, result.stdout

        labels = list(engines)
        _, reference = invoke("sjsonnet", capture=True)
        reference_json = json.loads(reference)
        outputs = {}
        for label in labels:
            _, output = invoke(label, capture=True)
            outputs[label] = {
                "bytes": output == reference,
                "json_value": json.loads(output) == reference_json,
                "length": len(output),
                "sha256": hashlib.sha256(output).hexdigest(),
            }
            if label != "jrsonnet" and output != reference:
                raise SystemExit(f"{case} / {label} differs from the sjsonnet reference")
        samples = defaultdict(list)
        for round_index in range(-3, args.rounds):
            rng.shuffle(labels)
            for label in labels:
                elapsed, _ = invoke(label)
                if round_index >= 0:
                    samples[label].append(elapsed)
        report[case] = {
            label: {"median_ms": round(statistics.median(times), 3), "samples_ms": times,
                    "output": outputs[label]}
            for label, times in samples.items()
        }
        for label, size in initial_heaps.items():
            report[case][label]["initial_heap"] = size
        args.output.write_text(json.dumps(report, indent=2) + "\n")
        print(case, {label: data["median_ms"] for label, data in report[case].items()}, flush=True)


if __name__ == "__main__":
    main()
