# Commix large allocation retry

On Scala Native 0.5.12, large allocation can return a null pointer if another mutator takes the free blocks just published by heap growth. The allocator now repeats the recovery loop, rechecks blocks published at the end of sweep, and reaches a safepoint while waiting for sweep. When another mutator wins the collection race, the losing allocator tries allocation again before growing the heap.

The burst workload ran on an Apple M3 Max with 4,194,304 retained nodes, four mutators, and six seconds per run. The initial heap was 1 GiB, the maximum heap was 8 GiB, and Commix used eight GC workers. Each measured allocation batch contained 512 small and 64 large allocations. Percentiles combine batches from completed runs. Throughput is the median of completed runs.

| Run | Commix | Completed | Allocations/s | Batch p99 (ms) | Batch p99.9 (ms) |
| --- | --- | ---: | ---: | ---: | ---: |
| Initial | Stock | 2/4 | 3,638,592 | 0.446 | 24.784 |
| Initial | Retry | 4/4 | 3,685,488 | 0.424 | 24.692 |
| Repeat | Stock | 1/6 | 3,115,488 | 0.430 | 24.525 |
| Repeat | Retry | 6/6 | 2,746,656 | 0.580 | 26.977 |

Across the two runs stock Commix finished 3/10 and the retry build finished 10/10. The repeat showed higher tail latency among completed retry runs. A separate trial with a 4 GiB cap could still exit on heap exhaustion.

[Initial trial](burst-8g.json) · [Repeat trial](burst-8g-repeat.json)
