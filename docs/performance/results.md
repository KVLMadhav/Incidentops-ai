# Performance results

Measured on one shared machine where the load generator, the API, PostgreSQL, Kafka and Redis compete for the same cores.
They show how the parts of this project compare with each other. They say little about production.
The numbers between the markers are written by `scripts/perf/render-results.py` from the raw files.

<!-- generated:start -->
NOT TESTED
<!-- generated:end -->

## How to repeat
Start a disposable stack with `./scripts/start.sh`, install k6, then run `bash scripts/perf/measure.sh`. `ROWS=50000` sets the data volume.
The thresholds in `loadtest/common.js` are targets, not results.
