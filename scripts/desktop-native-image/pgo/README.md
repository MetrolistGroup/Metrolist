# Native Image profile

Download `desktop-native-pgo-profile` from a successful `build-desktop-native.yml` run with `platform=linux-x64` and `train-pgo=true` into this directory. Commit its `default.iprof.gz` and `profile.json` together after reviewing the measurements. The profile contains compiler counters, method names and type names. It contains no application profile or audio fixture.

The initial training run is pending. No synthetic or empty profile is checked in. See [training and measurements](../../../docs/desktop-native-image.md#profile-guided-optimization).
