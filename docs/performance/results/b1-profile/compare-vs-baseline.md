| benchmark | metric | before median | after median | change % | 95% CI % | p | significant |
|---|---|---:|---:|---:|---:|---:|---|
| StartupBenchmark.coldStartup | timeToFullDisplayMs | 1459.8 | 1463.9 | +0.3 | [-14.8, +17.1] | 0.590 | no |
| StartupBenchmark.coldStartup | timeToInitialDisplayMs | 837.3 | 793.3 | -5.3 | [-12.6, +0.1] | 0.046 | no |
| StartupBenchmark.hotStartup | timeToInitialDisplayMs | 135.3 | 106.9 | -21.0 | [-47.7, +2.0] | 0.016 | no |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameCount | 1662.0 | 1497.0 | -9.9 | [-14.0, -5.2] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameDurationCpuMs p50/iteration | 59.2 | 67.9 | +14.6 | [+6.9, +19.3] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameDurationCpuMs p90/iteration | 71.7 | 81.6 | +13.7 | [+6.7, +19.8] | 0.001 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameOverrunMs p50/iteration | 66.2 | 80.5 | +21.6 | [+10.1, +27.0] | 0.000 | yes |
| StartupBenchmark.topLevelNavigationAndScheduleScroll | frameOverrunMs p90/iteration | 84.8 | 100.3 | +18.2 | [+9.0, +26.1] | 0.001 | yes |
| StartupBenchmark.warmStartup | timeToFullDisplayMs | 920.7 | 964.5 | +4.8 | [-1.2, +21.6] | 0.097 | no |
| StartupBenchmark.warmStartup | timeToInitialDisplayMs | 209.6 | 243.1 | +16.0 | [-14.9, +48.3] | 0.320 | no |
