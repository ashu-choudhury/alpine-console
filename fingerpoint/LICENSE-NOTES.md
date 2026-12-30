# Licensing, and why the binary is not here

This repository holds source only. No compiled binary that bundles the Cactus runtime is
published from here, and that is deliberate.

**Mirage weights** (`Cactus-Compute/mirage` on Hugging Face) are Apache-2.0. Free to use and
redistribute.

**Cactus Android runtime** (`com.cactuscompute:cactus-android` on Maven Central) is not open
source. Its LICENSE reads "Copyright (c) 2025 Cactus Compute, Inc. All Rights Reserved" and
then grants free use only to:

- individuals, for personal, educational, research or non-commercial purposes;
- educational institutions and students;
- registered non-profits;
- companies with under $2M in total funding and under $2M gross annual revenue.

Anyone outside those categories needs a commercial licence from Cactus
(founders@cactuscompute.com).

An individual using this for themselves is inside the grant. Publishing an APK that bundles
that runtime is distribution to people we cannot qualify, so `build.sh` fetches the AAR from
Maven Central at build time instead. That is ordinary dependency resolution, not
redistribution, and it keeps this repository clean.

If you build this for yourself, you are the individual the licence covers.
