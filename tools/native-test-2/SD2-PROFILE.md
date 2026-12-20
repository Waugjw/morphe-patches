# SD2 Profile 3 — YouTube Music 9.50.51

Experimental overlay over the pinned personal MPP. Enable Android Auto (phone browse bridge), Downloads (shared track store) and Smart downloads. Also select Smart loudness control and Manual song replacement for regression testing. Rebuild with rebuild.sh and run test-history.sh as in the tools README. Test with the original Smart Downloads switch and slider. The recent-played setting is independent.

## Boundaries checked in the APK

* hmi.g and hmi.c read account-scoped Ljll preferences. hmt.d checks local conditions before native work. hmw schedules offline_auto_offline. hmt.q remains responsible for the Google request.
* hqo.e and hmt.g receive Lamcu. Only Lamcr.c singles groups with a matching active identity are eligible. hmq.accept consumes Lamcw.b in two branches. Reordering a copy of that list preserves the original Laoza instances. hqm reads Laoza.c.c, tests existing tracks and native eligibility before Laixi.cc. hfz, hlr.l and aavm.a remain in charge of the native write. No direct write, ownership change, hand-built command, notification or deletion is issued by this overlay.
* If no native singles arrive, or if the queue is not ready, the original controller continues unchanged. Sorting may have no effect on membership. No evidence yet of an authorized insertion path for independently selected IDs. A shared-store completion check only removes priority. It cannot establish ownership, offline rights or playability. Other queue transitions are model tests only.
* FEmusic_history uses the phone browse bridge. Laqhl field 2 has repeated Laqhn, with verified next-page extension 52047593 and Laott field 1. Unknown entries, oversized cursors or over 128 pending branches make results incomplete. COMPLETE describes only the recognized chain. No claim of full account coverage. Home and at most one returned VLRD browse target are sampled. An ID absent from the last 2048 retained audio IDs may already have been heard.
* AES-GCM snapshot in no_backup with AndroidKeyStore and account-bound additional data. Checkpoint every four pages. No cursor saved. After process death a partial profile may be reused until the next rescan. A new scan starts at page one. The worker runs in the app process, with no guaranteed wakeup after Android kills it. Disable the native feature to stop refresh. Clear the profile from Morphe settings. No 2.0 cleanup until ownership can be established.

## Device validation still required

1. On a test account note existing manual and 1.0 tracks, slider, available storage and currently playing item. Enable Smart Downloads with Wi-Fi. Inspect Morphe history statistics after eligible idle time. Test network loss, app restart, account change and incognito. Never export responses or credentials.
2. Compare a native suggestion with the device's actual Smart Downloads collection. Observe the real system notification, download completion and ownership separately. Reopen in airplane mode and play a previously uncached track beyond its first minute. A shared-store match alone fails this test.
3. Exercise Oto Boost, Manual Song Replacement and playlist shelves. Check no manual or 1.0 tracks disappeared and no playback interruption or extra snackbar occurred.

## Profile 4 — native command evidence

In the six original 9.50.51 DEX files the only direct calls to hlr.l(Laoxs;Laozv;)Laoxf; are both in hfz.jx. hlr.l selects gwt.q("PPSDST"). aixi.cc appends the original Laoza to Laoxs.f. The new hooks inspect v4 after the dispatch block and immediately after move-exception on the two native "Failure saving smart downloaded single tracks" handlers. No change to the original exception handling or collection membership.

Counts are per in-memory queue. Submission requires a match on the current account, PPSDST, video ID and exact original candidate object. Concurrent replacement or copies can undercount. The synchronous save error is distinct from an asynchronous download failure. Neither successful dispatch nor a later shared-store completion proves offline rights, membership or playback. Zero observed responses may mean the queue was not ready or identity could not be verified. No independent authorized submission path established when recommendations are absent.

## Selector 5 — independent planning

HistorySelector.plan takes a scoped local profile, native slider value and a track-store lookup. It has no Smart Downloads response parameter. The profile retains audio extracted from history and samples Home plus at most one explicit VLRD Mix. Rebuilding from the encrypted history snapshot fetches Home again. Known completed tracks are skipped before applying the slider. A missing track store leaves candidate status unknown. A failed per-track future skips that ID. Neither case confers offline rights.

The JVM fixture uses synthetic watch commands, a synthetic Mix browse command, a multi-page history mock and a response with an empty e list. registerVerified is exercised after the session check boundary. The fixture does not test Android binding, live account access, server availability or playback.

The six original 9.50.51 DEX files have two direct calls to aixi.cc(Laoza;), both in hqm.accept, and two direct calls to hlr.l(Laoxs;Laozv;), both in hfz.jx. The former receive existing Lamcw.b entries and retain the original hmt.i / hqo.f gates. No direct method call with declared return type Laoza was found. This does not rule out generic deserialization or other paths. No verified conversion from a Home watch command to a native offline single. No synthetic Lamcw or PPSDST write is attempted.
