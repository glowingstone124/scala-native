# Compact Strings and sjsonnet

The prototype stores Latin-1 in one byte per UTF-16 code unit and other strings in two little-endian bytes per unit. Substrings share storage and retain code-unit offsets and lengths. The runtime commit includes the class library, literal lowering, Interflow, the Immix/Commix class-name reader, the LLDB formatter and regression tests.

## Equality of compact numeric arrays

Equality compares numeric elements directly when both arrays are compact ranges, sorted range merges, or floored index views. A floored view records the prefix forced by comparison so those elements can be read later without repeating the stack check. Comparison runs left to right and stops at the first mismatch. Apply the optional patch after `sjsonnet-compact-format-join.patch`. [Evaluator patch](sjsonnet-numeric-array-equality.patch)

| Focused workload | Compact join | Direct numeric equality | jrsonnet 0.5.0-pre98 |
| --- | ---: | ---: | ---: |
| Compare a generated array with a range of 300,000 values | 12.452 ms / 38.61 MiB | 5.854 ms / 4.81 MiB | 86.802 ms / 10.00 MiB |
| Compare two sorted merges of 600,000 values | 16.093 ms / 43.72 MiB | 5.969 ms / 4.86 MiB | 46.999 ms / 32.20 MiB |
| Stop on the first difference in arrays of 1,000,000 values | 5.256 ms / 20.09 MiB | 4.515 ms / 4.77 MiB | 257.053 ms / 26.02 MiB |
| Compare and then sum a generated array of 300,000 values | 13.630 ms / 38.72 MiB | 8.356 ms / 16.94 MiB | 88.233 ms / 14.45 MiB |

The focused run used 30 interleaved fresh processes and five separate peak RSS samples per engine and workload. All three engines produced equivalent JSON. The data includes the Jsonnet inputs, binary hashes and stdout hashes. [Focused timings, memory and inputs](numeric-equality-micro-87363.json)

| Full-suite seed | Samples per engine and fixture | Compact join wins | Direct numeric equality wins | Compact join time / jrsonnet | Direct numeric equality time / jrsonnet |
| --- | ---: | ---: | ---: | ---: | ---: |
| 28661 | 30 | 17/34 | 19/34 | 0.789 | 0.784 |
| 41387 | 30 | 17/34 | 17/34 | 0.797 | 0.800 |
| 57413 | 45 | 17/34 | 17/34 | 0.792 | 0.794 |

The full-suite runs used release-full, full LTO, the same synthetic PGO inputs, and a 96 MiB initial Immix heap on the Apple M3 Max. Both sjsonnet builds produced identical stdout on 35 of 35 fixtures. Wins and geometric mean time ratios use the 34 fixtures with equivalent JSON values from jrsonnet. In seed 28661, the candidate led on `bench.06` by 0.025 ms and on `member` by 0.049 ms. The lead on both fixtures changed across runs. [Seed 28661](numeric-equality-28661.json) · [Seed 41387](numeric-equality-41387.json) · [Seed 57413](numeric-equality-57413.json)

Scala 3.3.8 passed 695 sjsonnet JVM tests, 593 Native tests and 102 Scala.js evaluator tests, including a regression for stack checking after a comparison stops early. The PGO CLI matched 300 repeated stdout checks and 20 command-line cases. [Repeated output checks](engine-numeric-equality-immix-pgo-96m-verified.json)

## Compact String.join for large templates

The Scala Native patch resolves the output encoding and length up front, then copies each input into the final byte array. For a template with at least 16 Ki UTF-16 code units of static text and repeated uses of a single named slot, the sjsonnet Native formatter passes slices of the template and the replacement to `String.join`. JVM and Scala.js use the existing character-array formatter. Apply the runtime patch at the Scala Native repository root and the application patch after `sjsonnet-constant-array-render.patch`. [Scala Native patch](scala-native-compact-join.patch) · [sjsonnet patch](sjsonnet-compact-format-join.patch)

| Seed | Constant array wins | Compact join wins | Constant array time / jrsonnet | Compact join time / jrsonnet |
| --- | ---: | ---: | ---: | ---: |
| 18763 | 17/34 | 18/34 | 0.797 | 0.792 |
| 46841 | 19/34 | 18/34 | 0.793 | 0.790 |

| Seed | Large template with constant arrays | Large template with compact join | Large template with jrsonnet |
| --- | ---: | ---: | ---: |
| 18763 | 8.167 ms | 7.341 ms | 6.242 ms |
| 46841 | 7.535 ms | 6.750 ms | 5.590 ms |

Each run measured 30 interleaved fresh processes per fixture and engine on the Apple M3 Max. Both sjsonnet builds used the same synthetic PGO workloads, release-full, full LTO and an initial Immix heap of 96 MiB. The ratios are geometric means of the per-fixture median time ratios for the 34 fixtures with equivalent JSON values. Both sjsonnet binaries produced identical stdout on all 35 fixtures. The compact-join build led on `member` by 0.014 ms in each run. [Seed 18763](compact-format-native-18763.json) · [Seed 46841](compact-format-native-46841.json)

Scala Native passed 97 focused String tests with one ignored. Scala 3.3.8 passed 694 sjsonnet JVM tests, 592 Native tests and five focused Scala.js format tests. The compact-join CLI matched 300 repeated stdout checks and 20 command-line cases. [Repeated output checks](engine-compact-format-native-immix-pgo-96m-verified.json)

## Constant array comprehensions and batched JSON output

A single-generator comprehension with a scalar literal body can store the length and repeated value in a constant array view. The evaluator still checks the source expression and leaves its elements lazy. The byte renderer encodes a repeated scalar once and emits bounded batches of the value and separators. Apply the companion patch after `sjsonnet-inline-inheritance.patch`. [Constant array patch](sjsonnet-constant-array-render.patch)

| Focused workload | Inline inheritance | Constant arrays | jrsonnet 0.5.0-pre98 |
| --- | ---: | ---: | ---: |
| Render 300,000 copies of a number | 37.506 ms / 57.22 MiB | 4.760 ms / 5.42 MiB | 22.968 ms / 15.20 MiB |
| Render 8,000 copies of a string with escapes and Unicode | 115.618 ms / 100.56 MiB | 5.860 ms / 5.47 MiB | 13.330 ms / 13.58 MiB |
| Render 300,000 distinct numbers | 52.594 ms / 100.19 MiB | 52.323 ms / 100.23 MiB | 66.052 ms / 120.06 MiB |

The focused run used 20 interleaved fresh processes and five separate peak RSS samples per engine and workload. The raw data contains the Jsonnet inputs, binary hashes and stdout hashes. Both sjsonnet builds emitted identical stdout. All three engines produced equivalent JSON values. [Focused timings, memory and inputs](constant-array-micro-10537.json)

| Full-suite seed | Baseline wins | Inline inheritance wins | Constant array wins | Constant array time / jrsonnet |
| --- | ---: | ---: | ---: | ---: |
| 36301 | 18/34 | 18/34 | 18/34 | 0.793 |
| 62003 | 17/34 | 18/34 | 18/34 | 0.793 |
| 75139 | 18/34 | 19/34 | 18/34 | 0.788 |

The baseline is the indexed-arithmetic build below. Each sjsonnet binary used the same synthetic PGO workload, release-full, full LTO, and a 96 MiB initial Immix heap on the Apple M3 Max. Seeds 36301 and 62003 used 20 samples per fixture and engine. Seed 75139 used 25. All 35 sjsonnet outputs matched byte for byte. The ratios are geometric means of the median fresh-process times on the 34 fixtures with equivalent JSON across engines. `manifestTomlEx` produced a different JSON string. The constant-array build won one more fixture than the baseline in seed 62003, with a 0.002 ms lead on `member` over jrsonnet. [Seed 36301](constant-array-36301.json) · [Seed 62003](constant-array-62003.json) · [Seed 75139](constant-array-75139.json)

Scala 3.3.8 passed 693 JVM tests and 591 Native tests. The CLI matched 300 repeated stdout checks and 20 command-line cases. [Repeated output checks](engine-constant-array-immix-pgo-96m-verified.json)

## Word-at-a-time Latin-1 detection

The optional runtime patch checks the high bytes of four aligned UTF-16 code units at a time when constructing a compact string from a character array. It checks the leading and trailing units individually and preserves the managed copy into the compact backing array. Apply it from the Scala Native repository root. [Runtime patch](scala-native-latin1-word.patch)

| Seed | Baseline wins | Latin-1 wins | Baseline time / jrsonnet | Latin-1 time / jrsonnet | Template, baseline / Latin-1 / jrsonnet |
| --- | ---: | ---: | ---: | ---: | ---: |
| 18687 | 17/34 | 17/34 | 0.801 | 0.799 | 8.907 / 8.288 / 6.857 ms |
| 31327 | 17/34 | 17/34 | 0.795 | 0.793 | 8.178 / 7.738 / 6.167 ms |

Both sjsonnet binaries used the same application inputs and an Immix heap initialized to 96 MiB. Each binary was profiled independently using the same synthetic PGO inputs and measured over 20 interleaved fresh processes per fixture. The 34 output-equivalent fixtures determine the time ratios and win counts. Both sjsonnet builds matched stdout on all 35 fixtures. [Seed 18687](latin1-word-18687.json) · [Seed 31327](latin1-word-31327.json)

Scala Native passed 314 focused String, StringBuilder, StringBuffer and NIO tests, with eight ignored and one skipped. The test checkout included the default-filesystem experiment below. The timed executable overlaid the String change and matched 300 repeated stdout checks. The patch remains optional given the unchanged suite win counts. [Repeated output hashes](engine-latin1-word-immix-pgo-96m-verified.json)

## Inline fields in object inheritance

The experimental sjsonnet patch preserves single-field and small-object storage when adding a super object. Inherited key collection reads these fields in declaration order and applies each visibility override. Apply it after `sjsonnet-makearray-floor.patch` to reproduce the candidate. [Object inheritance patch](sjsonnet-inline-inheritance.patch)

| Workload | Baseline | Inline inheritance | jrsonnet 0.5.0-pre98 |
| --- | ---: | ---: | ---: |
| 100,000 overlays with field reads | 44.085 ms / 111.84 MiB | 41.607 ms / 101.62 MiB | 113.513 ms / 172.80 MiB |
| Render 25,000 inherited objects | 29.706 ms / 85.38 MiB | 28.095 ms / 76.86 MiB | 39.178 ms / 49.38 MiB |
| `bench.08` object Fibonacci | 4.490 ms / 5.11 MiB | 4.569 ms / 5.17 MiB | 3.839 ms / 3.11 MiB |

The focused comparison used 20 interleaved fresh processes and five peak RSS samples per engine and fixture. The full-suite runs used 20 interleaved fresh processes per engine and fixture. Both sjsonnet builds used literal PGO and a 96 MiB initial Immix heap on the Apple M3 Max. [Focused timings and inputs](inline-inheritance-micro-7219.json)

| Full-suite seed | Baseline wins | Inline wins | Baseline time / jrsonnet | Inline time / jrsonnet | kube-prometheus, baseline / inline / jrsonnet |
| --- | ---: | ---: | ---: | ---: | ---: |
| 8063 | 18/34 | 17/34 | 0.794 | 0.800 | 87.568 / 86.131 / 90.508 ms |
| 21947 | 17/34 | 18/34 | 0.802 | 0.806 | 92.974 / 91.571 / 95.868 ms |

The two sjsonnet builds matched stdout on all 35 fixtures in both runs. The runner now passes the pinned Graal vendor path directly. This gives both engines identical `std.thisFile` output on GraalVM CI and increases the number of comparable fixtures to 34. `manifestTomlEx` still produces a different JSON string. The geometric mean uses the 34 fixtures with equivalent results and favors the baseline over the inline candidate in both runs. [Seed 8063](inline-inheritance-8063.json) · [Seed 21947](inline-inheritance-21947.json)

Scala 3.3.8 passed 692 JVM and 590 Native tests. Applying the ten application patches in order to sjsonnet at `63734a0` reproduced the tested `Val.scala`. The candidate also passed 20 CLI cases and 300 repeated stdout checks. [Repeated output hashes](engine-inline-inheritance-immix-pgo-96m-verified.json)

## Default filesystem startup experiment

The runtime candidate accessed the default filesystem directly and deferred the Unix and Windows file attribute view maps until first use. With 50 interleaved processes, the `-e null` median was 4.262 ms versus 4.290 ms on the baseline and 3.446 ms on jrsonnet. Reading a file containing only `null` took 4.419 ms versus 4.371 and 3.684 ms. Across two 17-fixture runs, its geometric mean time relative to the baseline was 1.004 and 0.999. The published runtime uses the baseline filesystem initialization. [Null inputs](default-filesystem-null-3169.json) · [Seed 2123](default-filesystem-short-2123.json) · [Seed 9721](default-filesystem-short-9721.json)

## Indexed arithmetic in `std.makeArray`

Apply the patch after `sjsonnet-array-value-compare.patch`. For arrays of at least 64 elements, the evaluator can compute `std.floor((a * i + b) / d)` directly at the requested index. It matches the resolved standard-library builtin and checks that the numerator's integer operations are exact throughout the index range. The view caches forced elements and preserves the stack-limit check on their first evaluation. With expression profiling enabled, the ordinary callback path records each call. [Patch](sjsonnet-makearray-floor.patch)

| Workload | Previous Immix build | Indexed arithmetic | jrsonnet 0.5.0-pre98 |
| --- | ---: | ---: | ---: |
| `bench.06` | 4.219 ms / 5.62 MiB | 4.110 ms / 5.23 MiB | 4.069 ms / 3.58 MiB |
| Sum 2,000 generated values | 4.496 ms / 5.22 MiB | 4.241 ms / 4.80 MiB | 4.036 ms / 3.22 MiB |
| Sum 200,000 generated values | 20.416 ms / 48.50 MiB | 6.471 ms / 12.78 MiB | 58.024 ms / 9.33 MiB |

The focused comparison uses 20 interleaved fresh processes and five separate peak RSS samples per engine and case on Apple M3 Max. Both sjsonnet builds use release-full, full LTO, literal PGO and a 96 MiB initial Immix heap. In a separate diagnostic run of `bench.06`, the evaluator's builtin-call count fell from 2,024 to 24 and its thunk count from 2,020 to 20. [Focused timings and inputs](makearray-floor-micro-8131.json)

| Full-suite seed | Previous wins | New wins | Previous time / jrsonnet | New time / jrsonnet |
| --- | ---: | ---: | ---: | ---: |
| 4681 | 17/33 | 17/33 | 0.794 | 0.792 |
| 9727 | 17/33 | 16/33 | 0.795 | 0.792 |

Each full run uses 20 interleaved fresh processes per engine and fixture. Both sjsonnet builds matched stdout on all 35 fixtures. The aggregate uses the 33 fixtures with equivalent JSON across all three engines and the geometric mean of their median time ratios. The candidate's `bench.06` medians were 5.696 and 5.442 ms, against 5.726 and 5.498 ms for the previous build and 5.563 and 5.277 ms for jrsonnet. [Seed 4681](makearray-floor-4681.json) · [Seed 9727](makearray-floor-9727.json)

Scala 3.3.8 passed 692 JVM and 590 Native tests. The PGO executable matched 300 repeated reference outputs byte for byte and passed 20 CLI parity checks. The nine application patches applied in order to sjsonnet at `63734a0` and reproduced the tested Scala sources. [PGO output checks](engine-makearray-floor-immix-pgo-96m-verified.json)

## Lazy `std.makeArray` and array equality

Apply the [array equality patch](sjsonnet-array-value-compare.patch) after `sjsonnet-merged-ranges.patch`. For nonconstant callbacks, `std.makeArray` uses the existing lazy view starting at 64 elements. When both arrays are lazy or pure indexed views, equality reads values directly. It forces the left and right values in order and stops at the first difference. The new test covers callback order, cached results and short-circuiting on both sides of the threshold.

| Workload | Previous Immix build | Array equality patch |
| --- | ---: | ---: |
| Compare equal arrays of 2,000 elements | 4.114 ms / 5.58 MiB | 4.149 ms / 5.33 MiB |
| Compare equal arrays of 200,000 elements | 61.665 ms / 87.28 MiB | 36.659 ms / 70.56 MiB |
| Compare two 500,000-element arrays that differ at index zero | 5.873 ms / 20.38 MiB | 5.041 ms / 12.62 MiB |

These are medians of 20 fresh process timings and five separate peak RSS samples per fixture and engine using each binary's default heap. The data includes the fixture source. [Array equality measurements](array-micro-5617.json)

With a 96 MiB initial heap, the array equality build won 17/33 fixtures in both full-suite runs. Its geometric mean time ratios to jrsonnet were 0.788 and 0.796. The independently rebuilt range sort baseline at the same heap size won 17/33 and 16/33, with ratios of 0.788 and 0.798. The full-suite medians for `bench.06` were 4.916 and 6.197 ms with the patch and 4.831 and 6.049 ms for jrsonnet. [Seed 4219](immix-rebuild-4219.json) · [Seed 8677](immix-rebuild-8677.json)

The patch passed 689 JVM and 587 Native tests on Scala 3.3.8. At a 96 MiB initial heap, the PGO executable matched 300 reference outputs byte for byte and passed 20 CLI cases covering stdout, stderr and exit status. [PGO output checks](engine-array-value-compare-immix-pgo-96m-verified.json)

A fresh checkout at `63734a0` applied the eight application patches and rebuilt sjsonnet and its PGO profile with the same compact Scala Native toolchain. The rebuilt binary won 17/33 in both runs, with geometric mean time ratios of 0.802 and 0.793. The original array build won 16/33 and 17/33 in those runs. The rebuilt binary led on `member` by 0.043 and 0.058 ms and on kube-prometheus by 0.337 and 0.939 ms. `bench.06` and the large string template remained slower on sjsonnet. The rebuilt binary passed 300 byte-for-byte output checks and 20 CLI cases. [Seed 3181](array-value-rebuild-3181.json) · [Seed 6451](array-value-rebuild-6451.json) · [Rebuilt output checks](engine-array-value-rebuild-immix-pgo-96m-verified.json)

A separate Base64 decode experiment wrote directly into a managed byte array. A 9,000,000-byte unpadded case used 75.36 MiB of peak RSS, down from 84.02 MiB. One- and two-padding-character cases still needed an output copy. The change recorded the same 16/33 and 15/33 wins as its Immix baseline. [Decode measurements](base64-micro-3853.json)

## Immix initial heap size

The first sweep compared the default Commix and Immix heaps and initial Immix heaps from 8 to 256 MiB. It used 17 interleaved fresh processes and five peak RSS samples per case and setting. Both collectors used the range sort patch, release-full, full LTO and literal PGO. [Heap size sweep](range-immix-heap-2339.json)

| Workload | Default Immix | Immix at 64 MiB | Immix at 96 MiB | jrsonnet |
| --- | ---: | ---: | ---: | ---: |
| kube-prometheus | 91.640 ms / 116.14 MiB | 82.527 ms / 131.16 MiB | 86.263 ms / 116.77 MiB | 90.278 ms / 123.62 MiB |
| realistic2 | 78.083 ms / 109.17 MiB | 68.858 ms / 117.02 MiB | 72.391 ms / 105.14 MiB | 156.859 ms / 204.30 MiB |

The two full-suite runs used 20 interleaved fresh processes per engine and fixture on the Apple M3 Max. The table counts the 33 fixtures with equivalent JSON output against jrsonnet 0.5.0-pre98. The time ratio is the geometric mean of the per-fixture median time ratios. [Seed 3407](heap-full-3407.json) · [Seed 6929](heap-full-6929.json)

| Configuration | Wins | Time / jrsonnet | kube-prometheus (ms) |
| --- | ---: | ---: | ---: |
| Commix, default heap | 16/33, 16/33 | 0.812, 0.812 | 84.495, 89.116 |
| Immix, default heap | 16/33, 16/33 | 0.796, 0.788 | 89.352, 94.883 |
| Immix, 64 MiB | 16/33, 17/33 | 0.792, 0.787 | 81.615, 86.081 |
| Immix, 96 MiB | 17/33, 17/33 | 0.790, 0.794 | 84.517, 88.836 |
| jrsonnet 0.5.0-pre98 | — | 1.000, 1.000 | 87.124, 90.890 |

Set `GC_INITIAL_HEAP_SIZE=96M` for a direct CLI invocation. The benchmark runner clears inherited `GC_*` variables and accepts per-engine settings with `--initial-heap LABEL=SIZE`. Use the same sjsonnet executable for the default heap and the configured heap.

```sh
python3 bench.py --resources "$SJSONNET/bench/resources" --realworld "$REALWORLD" \
  --source "$BIN/sjsonnet-immix" --jrsonnet "$BIN/jrsonnet-pre98" \
  --candidate "immix64=$BIN/sjsonnet-immix" --initial-heap immix64=64M \
  --candidate "immix96=$BIN/sjsonnet-immix" --initial-heap immix96=96M \
  --candidate "commix=$BIN/sjsonnet-commix" \
  --rounds 20 --seed 3407 --output /tmp/heap-full-3407.json
```

## Lazy sorting of two integer ranges

Apply [the range sort patch](sjsonnet-merged-ranges.patch) after `sjsonnet-entry-io.patch`. For two compact ranges, `std.sort` computes the length of the prefix, the overlap containing two of each value, and the suffix. Constructing the sorted view and reading an index each take constant time. Rendering the full array still visits every element.

| Workload | Linear merge | Sorted view | jrsonnet 0.5.0-pre98 |
| --- | ---: | ---: | ---: |
| Index queries on two ranges of 200,000 elements | 10.523 ms / 21.86 MiB | 5.115 ms / 5.22 MiB | 17.342 ms / 14.03 MiB |
| Index queries on two ranges of 1,000,000 elements | 27.422 ms / 88.50 MiB | 4.947 ms / 5.22 MiB | 75.575 ms / 50.66 MiB |
| Full JSON output of 32,768 elements | 6.002 ms / 7.39 MiB | 6.088 ms / 7.17 MiB | 6.060 ms / 4.34 MiB |

These are medians of 20 interleaved CLI runs and five separate peak RSS samples per engine and fixture. The data contains the Jsonnet source for each case. [Range scaling data](merged-ranges-scaling-2717.json)

Across the existing 33 equivalent-output fixtures, the published linear merge won 16 and 17 cases in two runs. The sorted view won 16 each time. Geometric mean elapsed-time ratios to jrsonnet were 0.819 and 0.813 for the linear merge and 0.820 and 0.816 for the sorted view. Both used literal PGO and Commix. [Seed 1097](merged-ranges-1097.json) · [Seed 9629](merged-ranges-9629.json)

The patch passed 688 JVM and 586 Native tests on Scala 3.3.8 and 384 generated range comparisons against Python sorting. The PGO executable passed 300 repeated byte-for-byte stdout checks and 20 CLI parity cases. [Output checks](engine-array-merged-ranges-pgo-verified.json)

## Array evaluation and entry-file reads

`std.member` scans packed unsigned integers without boxing and checks compact ranges in constant time. It keeps the element evaluation order and short-circuiting behavior for general arrays. `std.sort` merges two concatenated compact ranges in linear time. Apply the [array patch](sjsonnet-array-ops.patch) after the four application patches through `sjsonnet-token-scan.patch`.

The CLI reads a source file into a growable byte array and decodes it as UTF-8 once at EOF. Apply the [entry file patch](sjsonnet-entry-io.patch) after the array patch. The six patches reproduce the tested sjsonnet sources at `63734a0`.

| Build | Cases ahead of jrsonnet | Geometric mean time / jrsonnet | member (ms) | bench.06 (ms) |
| --- | ---: | ---: | ---: | ---: |
| Published parser with literal PGO | 16/33, 16/33 | 0.809, 0.813 | 5.261, 6.066 | 5.478, 5.606 |
| Array evaluation | 17/33, 16/33 | 0.811, 0.814 | 5.188, 5.934 | 5.337, 5.448 |
| Array evaluation and entry-file I/O | 17/33, 16/33 | 0.810, 0.812 | 5.234, 5.854 | 5.418, 5.448 |
| jrsonnet 0.5.0-pre98 | | 1.000, 1.000 | 5.253, 5.708 | 5.133, 5.051 |

Both runs use the same arm64 macOS host, literal PGO, the default Commix heap and 20 interleaved fresh processes per engine and fixture. The aggregates use the 33 fixtures with equivalent JSON values. The entry-file build led on `member` in one run and on kube-prometheus in both at 86.0–87.0 ms versus 88.4–89.1 ms. The large string template still took 7.8–7.9 ms versus 5.7–5.8 ms. [Seed 1241](array-entry-io-1241.json) · [Seed 5279](array-entry-io-5279.json)

Scala 3.3.8 passed 688 JVM and 586 Native tests. The Native CLI checks covered UTF-8 across input-buffer boundaries, invalid UTF-8, directories, symlinks and stdin. The PGO binary passed 20 CLI parity cases and 300 repeated byte-for-byte stdout checks. [Output checks](engine-array-entry-io-pgo-verified.json)

## PGO with generated literal workloads

Build the revised parser with `--deployment-workloads --literal-workloads` to add a 12,000-element integer table and a generated text report to the existing PGO training set. The original four small programs still determine the Darwin symbol order. All 35 timing fixtures were held out from training. [PGO build script](build-pgo.py)

| Build | Cases ahead of jrsonnet | Geometric mean relative to jrsonnet | member (ms) | kube-prometheus (ms) |
| --- | ---: | ---: | ---: | ---: |
| Revised parser with deployment PGO | 17/33, 16/33 | 0.787, 0.798 | 5.243, 5.143 | 85.758, 83.059 |
| Revised parser with deployment and literal PGO | 17/33, 17/33 | 0.786, 0.798 | 5.073, 4.957 | 84.179, 83.288 |
| Revised parser with deployment PGO and delayed Commix workers | 17/33, 16/33 | 0.776, 0.786 | 5.117, 5.247 | 85.227, 84.604 |
| jrsonnet 0.5.0-pre98 | | 1.000, 1.000 | 5.315, 5.030 | 88.780, 86.630 |

Each run uses 20 interleaved fresh processes per engine and fixture with the default heap. The two matched-output aggregates cover 33 fixtures. The literal PGO build led on `member` by 4.6% and 1.5%. The large string template still took 8.064 and 6.626 ms against 6.097 and 4.638 ms. The delayed-worker build is a separate local experiment. [Seed 3793](extra-pgo-3793.json) · [Seed 7489](extra-pgo-7489.json)

The literal PGO executable matched 300 repeated stdout checks byte for byte and passed 20 CLI parity cases covering stdout, stderr and exit status. [Literal PGO output checks](engine-token-scan-literal-pgo-verified.json)

A fresh invocation of the build script produced a binary with slightly different machine code. It passed the same output and CLI checks. In two more runs it led on 16/33 fixtures each time, with geometric means of 0.788 and 0.804 times jrsonnet. Its `member` medians were 4.380 and 4.257 ms versus 4.296 and 4.250 ms. The majority observed with the first binary did not carry over to the rebuild. [Seed 1973](release-pgo-1973.json) · [Seed 8699](release-pgo-8699.json) · [Rebuild output checks](engine-token-scan-release-pgo-verified.json)

## Decimal literals, integer arrays and quoted strings

The parser scans unsigned decimal literals of up to 18 digits directly. An array of unsigned 32-bit literals can skip per-element expression parsing. Starting at 16 elements, each entry stores its source offset and value in one `Long` and constructs a number when read. Shorter arrays use the ordinary flat representation. Plain single- and double-quoted strings bypass the escape parser. The existing grammar handles mixed arrays, comments, numeric suffixes, escapes and diagnostic traces. Apply this patch after `sjsonnet-combined.patch`, `sjsonnet-import-resolution.patch` and `sjsonnet-parse-frames.patch`. [Parser patch](sjsonnet-token-scan.patch)

| Build | Cases ahead of jrsonnet | Geometric mean relative to jrsonnet | member (ms) | kube-prometheus (ms) |
| --- | ---: | ---: | ---: | ---: |
| CLI parsing and JSON frame reuse | 16/33, 16/33 | 0.806, 0.820 | 6.070, 5.185 | 83.440, 84.413 |
| Direct integer array construction | 15/33, 15/33 | 0.801, 0.811 | 5.088, 4.354 | 87.185, 85.965 |
| Revised parser | 16/33, 16/33 | 0.801, 0.806 | 5.160, 4.321 | 85.099, 82.836 |
| jrsonnet 0.5.0-pre98 | | 1.000, 1.000 | 4.982, 4.175 | 86.820, 85.953 |

Each seed measures 20 interleaved fresh processes per engine and fixture on the same arm64 macOS host, using the compact runtime, default Commix heap and extended PGO for sjsonnet. The aggregates use the 33 fixtures with equivalent JSON values. The revised parser reduced the median `member` time by 15.0% and 16.7% versus the preceding published build. The large string template took 8.027 and 6.893 ms, up from 7.649 and 6.681 ms. [Seed 2843](token-scan-2843.json) · [Seed 9919](token-scan-9919.json)

The patch stack reproduces the tested sjsonnet sources at `63734a0`. Scala 3.3.8 passed 686 JVM tests and 585 Native tests. The regular and PGO CLIs each passed 300 byte-for-byte reference checks, 20 CLI parity cases and 423 generated array and parser depth comparisons. [Output checks](engine-token-scan-verified.json) · [PGO output checks](engine-token-scan-pgo-verified.json)

## Native CLI parsing and JSON imports

The one-shot Native CLI uses `ParseCache.EmptyCache` and skips hashing the contents of each source file for the parse cache. The evaluator already memoizes imports by path within the invocation. Shared parse caches still key entries by path and content hash. Debug stats count and time actual parses. The JSON import visitor reuses its array and object buffers by nesting depth. Each parsed container owns its values, and objects with identical ordered keys can share immutable key and sort-order arrays. Apply the patch after `sjsonnet-combined.patch` and `sjsonnet-import-resolution.patch`. [Parsing patch](sjsonnet-parse-frames.patch)

Both sjsonnet binaries use Commix, full LTO, and the extended PGO training workload. Each run uses the default heap and 20 interleaved fresh processes per fixture and executable. The aggregates cover the 33 fixtures with equivalent JSON values across engines.

| Build | Wins vs jrsonnet | Geometric mean time / jrsonnet | kube-prometheus (ms) |
| --- | ---: | ---: | ---: |
| Import resolution with extended PGO | 15/33, 15/33 | 0.825, 0.829 | 94.174, 91.100 |
| CLI parsing and JSON frame reuse with extended PGO | 16/33, 16/33 | 0.822, 0.824 | 91.166, 88.430 |
| jrsonnet 0.5.0-pre98 | — | 1.000, 1.000 | 92.224, 89.710 |

[Timing seed 9517](parse-cold-9517.json) · [Timing seed 6121](parse-cold-6121.json)

On Scala 3.3.8, the patch passed 683 JVM and 582 Native tests through Mill. Each of the two CLI builds matched the sjsonnet reference byte for byte across 300 invocations. The PGO build also matched stdout, stderr, and exit status in 20 CLI parity cases. [Output checks](engine-parse-frames-verified.json) · [PGO output checks](engine-parse-frames-pgo-verified.json)

## Import resolution and deployment profiles

The import patch parses each name once and checks candidate files in priority order. Regular imports stop at the first eligible file. Debug mode still reports the full candidate list. Apply this patch after `sjsonnet-combined.patch`. [Import resolution patch](sjsonnet-import-resolution.patch)

The extended PGO profile adds two synthetic programs for service deployments and build pipelines. The four original programs still supply the Darwin symbol order. All 35 timing fixtures were held out from profile training. Each cell lists the two interleaved runs, with 20 fresh CLI invocations per fixture and executable. The aggregates cover the 33 fixtures with equivalent JSON values across engines.

| Build | Wins vs jrsonnet | Geometric mean time / jrsonnet | kube-prometheus (ms) |
| --- | ---: | ---: | ---: |
| Combined PGO | 15/33, 15/33 | 0.835, 0.836 | 93.916, 96.690 |
| Import resolution with the original PGO profile | 15/33, 15/33 | 0.837, 0.841 | 91.368, 94.533 |
| Import resolution with the extended PGO profile | 15/33, 15/33 | 0.829, 0.826 | 90.719, 92.683 |
| jrsonnet 0.5.0-pre98 | — | 1.000, 1.000 | 87.431, 91.685 |

[Timing seed 7159](mixed-7159.json) · [Timing seed 6343](mixed-6343.json)

On Scala 3.3.8 the import patch passed 681 JVM tests and 580 Native tests through Mill. The Native tests used an arm64 JDK 21 and the host OpenSSL archive. Each measured import executable also matched the reference byte for byte on all 300 repeated runs and matched the 20 CLI parity cases. [Import output checks](engine-resolve-verified.json) · [Original PGO output checks](engine-resolve-pgo-verified.json) · [Extended PGO output checks](engine-resolve-pgo-deployments-verified.json)

Pass `--deployment-workloads` to the Darwin PGO build script to generate and train on both additional programs. [PGO build script](build-pgo.py)

## Combined application and runtime changes

The runtime scans compact bytes for ASCII a machine word at a time and uses the fast path for both UTF-8 and US-ASCII. The combined sjsonnet patch calls the existing OpenSSL dependency directly for five message digests, computes function metadata on demand, batches escapes in long rendered strings, reuses decoded tokens and ordered field layouts in JSON imports, and encodes Base64 into its output array. The native linker detected no reachable Java thread creation after the digest change and omitted support for Java threads in the CLI binary. Commix still uses its own GC threads. [Patch for sjsonnet at 63734a0](sjsonnet-combined.patch)

The same Apple M3 Max ran each engine 20 times per case per seed. The values below are geometric means of the per-case median-time ratios to jrsonnet 0.5.0-pre98. The two fixtures with unequal JSON values between engines are present in the data and excluded from these aggregates.

| Variant | Wins in both runs | Time / jrsonnet, two seeds |
| --- | ---: | ---: |
| Corrected compact runtime and earlier CLI changes | 12/33 | 1.003, 1.005 |
| OpenSSL digest and lazy metadata changes with PGO | 15/33 | 0.839, 0.833 |
| Combined | 15/33 | 0.873, 0.871 |
| Combined with PGO | 15/33 | 0.830, 0.831 |

Combined PGO reduced kube-prometheus from 155.4–158.4 ms to 94.2–94.3 ms against 87.2–87.9 ms on jrsonnet. The large string template dropped from 12.2–12.7 ms to 8.1–8.5 ms against 5.5–5.8 ms. [Combined timing seed 6733](combined-6733.json) · [Combined timing seed 9029](combined-9029.json) · [Digest and metadata timing seed 1567](engines-1567.json) · [Digest and metadata timing seed 5282](engines-5282.json)

The Scala Native ASCII change passed 130 focused tests, with one ignored. The sjsonnet patch passed 681 JVM and 580 Native tests on Scala 3.3.8 with the normal Mill test entry points and the platform runtime dependencies. The test link used the host's arm64 OpenSSL archive. Both combined CLI binaries also passed 20 command-line parity cases, 30 independent digest vectors and 300 repeated byte-for-byte comparisons each using the experimental runtime. Run repeated GraalVM checks from the same working directory as their reference because the fixture observes the current path. [Combined output checks](engine-combined-verified.json) · [Combined PGO output checks](engine-combined-pgo-verified.json)

Apply the combined patch to the pinned sjsonnet checkout and build with the compact runtime using release-full and full LTO. The non-PGO measurement uses the Darwin link with static libcrypto, dead stripping, and only `_main` exported. The PGO measurement uses the same link options with the profiles and symbol ordering created by the build script. The script trains on four small synthetic Jsonnet programs. [PGO build script](build-pgo.py)

## Results after the Commix string-copy fix

Commit `87c66f9c8` keeps the source `Array[Char]` reachable while allocating and filling the compact byte array. In the earlier tuned Commix build a repeated large string template intermittently contained zero characters. In this run all 300 sjsonnet outputs matched the reference, including 128 runs of that template and 40 of GraalVM CI. The 33 other cases ran four times each. The binary with the original linker settings also matched in all 142 checks. The focused native tests reported 129 passes and one ignored test. All 20 CLI checks matched stdout, stderr and exit status. [Tuned output checks](managed-copy-check.json) · [Original-link output checks](managed-copy-dynamic-check.json)

The measured sjsonnet candidate combines the corrected runtime, Commix, the three sjsonnet startup changes and the Darwin link changes. This comparison used 20 samples per case and engine, seed 113, on the Apple M3 Max. The RSS run used five fresh processes per case and engine. The JSON key-reuse and PGO variants still have results from before the fix.

| Build | Wins vs jrsonnet | Geometric mean time / jrsonnet | kube-prometheus time (ms) | kube-prometheus peak RSS (MiB) |
| --- | ---: | ---: | ---: | ---: |
| sjsonnet UTF-8 reference | 10/33 | 1.183 | 163.913 | 172.5 |
| sjsonnet with the corrected compact runtime | 12/33 | 1.012 | 159.637 | 156.8 |
| jrsonnet | — | 1.000 | 89.230 | 123.7 |

Across the 33 comparable cases the corrected build took 14.5% less time than the sjsonnet reference by geometric mean. On kube-prometheus it used 9.1% less peak memory. This comparison measures the combined runtime, application startup and link changes. [Timing samples](managed-copy-timing.json) · [RSS samples](managed-copy-rss.json)

## Original timing runs

The tuned Commix timing below includes a case that later produced incorrect output in repeated runs. Its original win count and ratio are provisional.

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

The single saved output check per sjsonnet variant in both timing runs matched the reference byte for byte on all 35 cases. Repeated checks below found a failure that these captures missed. The JSON values from jrsonnet differed on `graalvm-ci` and `manifestTomlEx`. Both are present in the raw files and excluded from the 33-case aggregates.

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

## Repeated output checks

The first profile-guided optimization (PGO) run stopped on `graalvm-ci` when the JSON key-reuse executable exited with status 1. A new 24-round comparison passed that case and stopped at `large_string_template` when the same executable returned zero but emitted different JSON. The follow-up below checked the full stdout hash from every invocation of the latter fixture, with 32 fresh processes per executable in shuffled order. [Per-build counts and reference digest](template-correctness.json)

| Build | Correct outputs / 32 |
| --- | ---: |
| Stock, UTF-8 reference, early compact, early CLI, early CLI + link settings | 32 each |
| Tuned Commix, original link | 22 |
| Tuned Commix, restricted exports and static crypto | 19 |
| Tuned Immix, restricted exports and static crypto | 32 |
| Tuned Commix + JSON key reuse | 20 |
| Tuned Commix + JSON key reuse + PGO | 26 |

The early compact build used checked array access in `unitAt`. The tuned binaries also included a later character-access optimization and an updated deprecated `getBytes` overload. The repeated failures include a build that predates JSON key reuse and PGO. The reported PGO full-suite comparison remains incomplete.

The Darwin profile build compiled the generated LLVM modules with instrumentation, ran four synthetic training programs three times each, merged the 12 profiles and used the resulting profile and a 1,544-symbol order file for the final link. The training inputs are embedded in the build script. [PGO build script](build-pgo.py)
