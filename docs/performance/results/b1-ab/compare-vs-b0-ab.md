| benchmark | metric | before median | after median | change % | 95% CI % | p | significant |
|---|---|---:|---:|---:|---:|---:|---|
| StartupBenchmark.coldStartup | timeToFullDisplayMs | 1597.2 | 1656.1 | +3.7 | [-11.2, +15.7] | 0.320 | no |
| StartupBenchmark.coldStartup | timeToInitialDisplayMs | 776.3 | 876.9 | +12.9 | [+4.7, +25.0] | 0.003 | yes |
| StartupBenchmark.hotStartup | timeToInitialDisplayMs | 115.6 | 110.1 | -4.8 | [-27.3, +27.3] | 0.836 | no |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameCount | 1552.0 | 1764.0 | +13.7 | [+9.8, +16.8] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameDurationCpuMs p50/iteration | 64.6 | 56.7 | -12.3 | [-16.1, -7.2] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameDurationCpuMs p90/iteration | 78.5 | 68.5 | -12.8 | [-17.6, -9.7] | 0.001 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameOverrunMs p50/iteration | 74.7 | 62.4 | -16.5 | [-21.7, -11.0] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameOverrunMs p90/iteration | 96.1 | 79.9 | -16.8 | [-21.3, -12.5] | 0.002 | yes |
| StartupBenchmark.warmStartup | timeToFullDisplayMs | 981.3 | 991.0 | +1.0 | [-13.3, +14.0] | 0.967 | no |
| StartupBenchmark.warmStartup | timeToInitialDisplayMs | 224.9 | 250.9 | +11.6 | [-30.5, +117.9] | 0.384 | no |
