# Compact Strings and sjsonnet

On an Apple M3 Max, changing the Scala Native string representation lowered median peak RSS for `kube-prometheus` from 173.6 to 158.8 MiB against the UTF-8 reference build. Elapsed time varied by workload. In the first paired timing run the compact runtime beat jrsonnet on 10 of 33 comparable cases, and the rebuilt stock runtime won 9. Across these 33 cases the compact runtime took 1.007× the stock runtime's time by geometric mean.

The prototype stores Latin-1 in one byte per UTF-16 code unit and other strings in two little-endian bytes per unit. Substrings share storage and retain code-unit offsets and lengths. The runtime commit includes the class library, literal lowering, Interflow, the Immix/Commix class-name reader, the LLDB formatter and regression tests.

## Results

Each ratio is the geometric mean of the 33 per-case median CLI times divided by the corresponding jrsonnet median from the same run. A ratio below 1 favors sjsonnet. Wins count cases with a strictly lower median.

| Timing run | Build | Wins vs jrsonnet | Time / jrsonnet | kube-prometheus (ms) |
| --- | --- | ---: | ---: | ---: |
| A/B | Rebuilt stock 0.5.12 | 9/33 | 1.168 | 163.865 |
| A/B | Compact runtime | 10/33 | 1.176 | 163.142 |
| A/B | jrsonnet | — | 1.000 | 89.241 |
| Tuned | UTF-8 reference | 10/33 | 1.155 | 151.359 |
| Tuned | Compact runtime | 9/33 | 1.164 | 152.814 |
| Tuned | Compact + sjsonnet startup and link changes, Commix | 12/33 | 1.004 | 146.885 |
| Tuned | Compact + sjsonnet startup and link changes, Immix | 12/33 | 0.984 | 156.796 |
| Tuned | jrsonnet | — | 1.000 | 81.792 |

| Build | kube-prometheus median peak RSS (MiB) |
| --- | ---: |
| UTF-8 reference | 173.6 |
| Compact runtime | 158.8 |
| Tuned Commix | 155.1 |
| Tuned Immix | 160.5 |
| jrsonnet | 124.5 |

All measured sjsonnet variants in both timing runs matched the reference output byte for byte on all 35 cases. The JSON values from jrsonnet differed on `graalvm-ci` and `manifestTomlEx`. Both are present in the raw files and excluded from the 33-case aggregates.

## Builds and measurements

- The host was an arm64 Apple M3 Max running macOS 27.0.1 (26A434). Scala 3.3.8, Scala Native 0.5.12 (`65dd513df188300d0180514ad828308facc5ca61`), release-full and full LTO. sjsonnet was built from `databricks/sjsonnet@63734a07f14ccb14d8d47355974dce3c7e3ebc0f`. The jrsonnet executable reported `0.5.0-pre98`.
- [ab.json](ab.json) contains 15 samples per engine and case, seed 5291. `rebuilt` uses the stock toolchain. `compact` changes the Scala Native runtime and toolchain with the same sjsonnet source. `cli` adds sjsonnet startup changes, and `linked` also restricts exported symbols, dead-strips unused code and links libcrypto statically.
- [tuned.json](tuned.json) contains 20 samples per engine and case, seed 113. `commix` and `immix` both use the compact runtime, the single-file CLI fast path, lazy default standard library, deferred native YAML patterns and the Darwin link settings. Both use the stock collector algorithms in Scala Native 0.5.12.
- [rss.json](rss.json) contains five samples per engine and case, seed 568211. Each sample is the peak resident size in bytes reported by Darwin `/usr/bin/time -lp` for one process. The `baseline` column here and `sjsonnet` columns in both timing runs use the earlier UTF-8 optimization on top of 0.5.12. [Reference patch](reference-utf8.patch)
- Each timed invocation starts a fresh CLI process with stdout discarded and inherited `GC_*` overrides cleared. Each case started with three warm-up rounds. Engine order was shuffled within every warm-up and measurement round. Output checks were run separately. The harness passes `--max-stack 50000` to jrsonnet on `bench.07`.
- The focused native test run reported 129 passes and one ignored test. The UTF-8 parity program produced the same 6,823 output lines as the baseline. Eight physical-layout and GC class-name assertions passed.

## Reproducing a run

Apply the companion patch in a checkout of sjsonnet at the commit above with `git apply /path/to/sjsonnet.patch`. The three startup changes were used for the tuned results. The fourth change, in `Importer.scala`, reuses the keys and sorted order of successive JSON objects and was tested in a later experiment. To build the tuned configuration from the patch, add `--exclude='sjsonnet/src/sjsonnet/Importer.scala'` to `git apply`. [sjsonnet patch](sjsonnet.patch)

Use the `cpp_suite` and `go_suite` directories under sjsonnet's `bench/resources`. The two larger entry files are under `tests/realworld` in `deltarocks/jrsonnet@593ddbc3c43c1e8ac3e0da056d4996a67de3d2ee`. Copy those entry files into a directory containing the recorded Jsonnet Bundler manifests and install the vendored inputs there. The run used kube-prometheus at `392c6c5e8e83c9a0f76355d4b0837dccf76ad7ea` and Graal at `d24e4efdac60ee798d7a795cf015f084556c912e`. [Dependency manifests](realworld)

With built binaries available, the timing driver accepts their paths explicitly. The tuned run used this engine order and seed.

```sh
python3 bench.py --resources "$SJSONNET/bench/resources" --realworld "$REALWORLD" \
  --source "$BIN/sjsonnet-utf8-string" --jrsonnet "$BIN/jrsonnet-pre98" \
  --candidate "compact=$BIN/sjsonnet-candidate" \
  --candidate "commix=$BIN/sjsonnet-cli-tuned-local-static" \
  --candidate "immix=$BIN/sjsonnet-immix-local-static" \
  --rounds 20 --seed 113 --output /tmp/compact-tuned.json
```

The initial profile-guided optimization (PGO) comparison stopped on `graalvm-ci` when the JSON key-reuse build exited with status 1. Its partial timing file does not establish a suite-wide result.
