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

## Transfer 6 — one-track trial (9.50.51 only)

The former 1.0 worker posted a main-thread callback then returned true. Manual in-app downloads can enter from an original ADD or a generated command, record a UI tap and use the app router. The offline resolver gtg.c eventually calls hlk.e, which starts asynchronous work and returns void. Its return proves no server response.

The trial uses a single shared process slot. For testing 2.0, leave Morphe 1.0 off and enable native Smart Downloads, Android Auto and Downloads. The 2.0 observer follows one matching dispatched PPSDST item. It does not change Google's batch size or turn PPSV into PPSDST. Without native singles there is no independent PPSDST dispatch. The separate 1.0 path requires a same-ID original allowed ADD from a first-page history shelf service menu. NO_VERIFIED_ADD is a local stop before dispatch. Neither an upsell nor an unauthorized renderer is substituted. The experimental Music build disables the declined-player-response replacement globally because that callback has no reliable trial identity. This can also change manual download behavior.

hnx.h reads a snapshot by ID. hnx.d can return WAITING_IN_QUEUE with no transfer. Require hnx.n(hsm.f()) to show an actual queued/pre-transfer or transferring record. Require TRANSFER_STATE_COMPLETE, PLAYABLE and hnx.t for completion. hnx.t itself checks the same PLAYABLE enum. A local timeout does not imply denial. An ERROR_POLICY or ERROR_EXPIRED is native policy evidence, not an HTTP response. A later transfer on the same ID could be initiated by another source. No unique server request identifier is available here.

After a matching completion, read the same downloads_library singles index as hfz.jx via hov.a(gwt.j()), aofn.l() and wip.h. Verify actual collection display separately. On a device, start with a previously unsaved, uncached candidate, compare the native Smart Downloads collection before and after, force-stop, enable airplane mode, reopen from that collection, then seek past cached audio. No device result obtained in this environment.

Automatic eviction and 1.0 manual removal/reset through the shared remover are disabled, since legacy flags cannot prove exclusive ownership. Exporter-based reconciliation is disabled. The test does not auto-advance to another download or automatically retry an ambiguous dispatch. Restart the process between isolated tests.

## Isolated 7 — one-track observer

Enable Morphe Debug Logs first, then turn on “2.0 · Thử một bài trong phiên này” in Smart Downloads. Native Smart Downloads must also be enabled. Use the Android Auto, Downloads and Smart downloads patches. The test toggle defaults off on process restart. Turn it off to invalidate the trial and erase the local profile. This does not cancel native offline work or delete saved music.

The trial observes one matching item of a native PPSDST dispatch, preserving both membership and order. It does not initiate a manual download, change the native scheduler or submit IDs when Google provides no singles. DISPATCHED is a native command return. ACCEPTED requires queue/pre-transfer evidence. DOWNLOADING requires a transferring record. COMPLETED needs native transfer completion and PLAYABLE. The shared snapshot cannot prove a unique initiating request, UI membership or actual offline playback. Check those on-device. No HTTP code is inferred from policy errors.

Filter logcat with adb logcat -s MorpheSD2:I or export Debug Logs and search for [MorpheSD2]. Only native status codes and fixed messages are logged, with a masked ID for the matched candidate. At most 40 distinct entries per trial. Filter other app logs before sharing. Debug buffer export requires enabling debug before the events.

The personal MPP manual DownloadsPatch, InAppDownloadState and original 1.0 worker are unchanged. The 1.0 removal guard remains closed for shared PPSV ownership. Legacy 1.0 worker flags are not 2.0 evidence. The only deliverable is the five-part MPP.

## Refresh 8 — guarded native refresh

Galaxy A03 evidence from Isolated 7: ARMED observer_only then LOCAL_SELECTED after 6.438 s, 131 candidates, zero verified responses or dispatches. No native refresh was initiated by the observer. The missing 90-second entry cannot establish that the application was still running, that the plan stayed current or that the server refused a request.

9.50.51 hml.c calls aajw.c after a deferred auto-offline run. hmw implements that scheduler. Its c(String) routes to the native job or the entity scheduler with zero initial delay. hqo.e uses aacg.i for scheduling. Refresh 8 captures hmw after its fields are initialized, checks the provider against the plan and uses the live sync identity without persisting it. One invocation per opt-in, no forced sync, no synthetic Lamcu, no fabricated entitlement or PPSDST write. hmt.d still performs the original checks. The aajx.c return 0 means the request returned a response, 1 means the native wqu error path. Neither is proof of a single-track download. hqo.b entry alone does not prove a network request.

A native refresh is account-wide and the application can reconcile its own collection. To avoid initiating a refresh over existing smart content, any nonempty or unreadable aofn.j/k/l blocks the request. There is no delete call in this feature. This check is a snapshot, not a lock on concurrent native work. Turning the trial off stops Morphe monitoring and future attempts but cannot recall an already scheduled native job. Normal Google activity is independent.

Enable debug logging before the trial. REFRESH_REQUEST and REFRESH_RETURN refer only to scheduling. WAIT is checked on a separate timer at 15 and 90 seconds, duplicate reasons are suppressed. No device evidence yet for the new scheduler path. The 131-ID JVM fixture uses synthetic IDs and fake providers and does not reproduce a live server response.
