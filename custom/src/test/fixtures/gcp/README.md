# GCP resource detection fixtures

Copied from `distributions/gcp-resource-detection/fixtures/` in the private `dash0hq/oss-internal` repository.
The layout of a scenario is described there.

Don't edit these files. Change the fixtures in `oss-internal` and copy them again.
To check for drift, diff this directory against the original.

`GcpFixturesTest` runs every scenario against `GcpDetection`, except `opt-out`.
The distribution reads `DASH0_GCP_RESOURCE_DETECTION` where it adds the detector, and the tests of each configuration path cover it there.
