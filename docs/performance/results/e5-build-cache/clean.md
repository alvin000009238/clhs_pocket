| scenario | n | median ms | p90 ms | min ms | max ms | CV % |
|---|---:|---:|---:|---:|---:|---:|
| clean assembleDemoDebug (warm daemon) | 6 | 35226 | 36930 | 32640 | 37350 | 5.4 |
| clean assembleDemoDebug, local build cache hit | 6 | 1684 | 1767 | 1565 | 1785 | 4.9 |
| clean assembleDemoDebug, build cache enabled, every task re-executed and stored (miss) | 6 | 43228 | 50200 | 38299 | 50903 | 11.9 |
| clean assembleProductionRelease, local build cache hit | 4 | 2879 | 2945 | 2543 | 2963 | 6.6 |
