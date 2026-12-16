# Third-party notices

## adblock-rust (Brave)

Tov's ad/tracker filtering engine is **adblock-rust** by Brave
Software, used unmodified from crates.io as the `adblock` crate
(version 0.13.6) through Tov's own JNI bridge in
`rust/adblock-jni/`.

- Source: https://github.com/brave/adblock-rust
- Licence: **Mozilla Public License 2.0 (MPL-2.0)** —
  https://www.mozilla.org/en-US/MPL/2.0/

The MPL-2.0 licence text ships with the crate. No adblock-rust
source files are modified or vendored in this repository; the
crate is fetched at build time by Cargo. Its transitive Rust
dependencies (regex, serde, flatbuffers, selectors, cssparser,
addr, idna, and others) are likewise fetched by Cargo and carry
their own licences (mostly MIT / Apache-2.0), recorded in
`rust/adblock-jni/Cargo.lock` once generated.

## jni crate

The JNI bindings use the `jni` crate from crates.io
(https://github.com/jni-rs/jni-rs), dual-licensed MIT / Apache-2.0.

## Filter lists (downloaded at runtime, never bundled)

No filter list is packaged in the APK. On first use and then
about every three days, Tov downloads the community lists below
from their upstream servers and caches them in app-private
storage. Each list remains under its own licence:

| List | Upstream | Licence |
| --- | --- | --- |
| uBlock filters (core, Badware risks, Privacy, Quick fixes, Unbreak) | https://github.com/uBlockOrigin/uAssets | GPL-3.0 |
| uBlock filters – Annoyances (cookies, others) | https://github.com/uBlockOrigin/uAssets | GPL-3.0 |
| EasyList | https://easylist.to | CC BY-SA 3.0 |
| EasyPrivacy | https://easylist.to | CC BY-SA 3.0 |
| EasyList Cookie List (Fanboy's Cookiemonster) | https://secure.fanboy.co.nz | CC BY-SA 3.0 |
| AdGuard Mobile Ads filter | https://filters.adtidy.org | GPL-3.0 (AdGuard filters) |

Because the lists are fetched by the user's device directly from
upstream at runtime, they are not redistributed as part of Tov.
