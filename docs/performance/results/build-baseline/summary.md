| scenario | n | median ms | p90 ms | min ms | max ms | CV % |
|---|---:|---:|---:|---:|---:|---:|
| assembleDemoDebug, no change | 10 | 224 | 268 | 183 | 275 | 14.5 |
| Configuration only (configuration cache discarded) | 10 | 384 | 458 | 336 | 470 | 12.1 |
| assembleDemoDebug after non-ABI Kotlin change | 10 | 2216 | 2608 | 2103 | 2911 | 11.2 |
| assembleDemoDebug after ABI Kotlin change | 10 | 2478 | 2799 | 2083 | 3220 | 13.1 |
| clean assembleDemoDebug (warm daemon) | 6 | 32685 | 34002 | 30481 | 34064 | 4.3 |
| clean assembleProductionRelease (warm daemon, R8) | 4 | 104576 | 105339 | 101683 | 105567 | 1.6 |
