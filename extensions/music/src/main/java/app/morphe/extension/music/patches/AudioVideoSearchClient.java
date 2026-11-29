/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.album.PlayAlbumSongsPatch;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.requests.Requester;

import static app.morphe.extension.music.patches.AudioVideoSearch.*;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.AUDIO_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.INNERTUBE_KEY_QUERY;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.INNERTUBE_URL;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;

/** Bounded metadata requests. Always asks YouTube Music for playback eligibility. */
final class AudioVideoSearchClient implements AudioVideoSearch.Catalog {
    private static final String WEB_SEARCH = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA==";
    private static final String APP_VERSION = "7.27.52";
    private static final String APP_AGENT = "com.google.android.apps.youtube.music/" + APP_VERSION
            + " (Linux; U; Android 14)";
    private static final int MAX_MUSIC_RESULTS = 12;
    private static final int MAX_BODY_BYTES = 1_048_576;
    // Only the Android Music search response contains the larger discovery payload.
    private static final int MAX_MORPHE_SEARCH_BYTES = 2 * MAX_BODY_BYTES;
    private static final int MAX_REQUESTS = 8;
    private static final int MAX_DEPTH = 22;
    private static final int CONNECT_TIMEOUT_MS = 1_500;
    private static final int READ_TIMEOUT_MS = 2_000;
    static final long SEARCH_TIMEOUT_MS = 13_000;
    private static final long DISCOVERY_TIMEOUT_MS = 8_000;
    private static final long SOURCE_TIMEOUT_MS = 3_000;
    private static final long RESERVED_DISCOVERY_MS = 1_000;
    private static final long REQUEST_TIMEOUT_MS = 2_000;

    private enum Client { ANDROID_MUSIC, WEB_REMIX, WEB }

    private final EnableAudioVideoSwitchPatch.Condition current;
    private final long startedNanos = System.nanoTime();
    private final long operation;
    private final long deadlineNanos = startedNanos + TimeUnit.MILLISECONDS.toNanos(SEARCH_TIMEOUT_MS);
    private final long discoveryDeadline = startedNanos + TimeUnit.MILLISECONDS.toNanos(DISCOVERY_TIMEOUT_MS);
    private final Locale locale = Requester.getAppLocale();
    private final String date;
    private int requests;
    private int verificationRequests;

    @Override
    public int verificationSlots() {
        return Math.min(4, MAX_REQUESTS - requests + verificationRequests);
    }

    AudioVideoSearchClient(EnableAudioVideoSwitchPatch.Condition current, long operation) {
        this.current = current;
        this.operation = operation;
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        date = format.format(new Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)));
    }

    @Override
    public Native nativeInfo(String videoId) throws IOException, JSONException {
        JSONObject response = request(INNERTUBE_URL + "next" + INNERTUBE_KEY_QUERY, Client.WEB_REMIX,
                new JSONObject().put("videoId", videoId).put("isAudioOnly", true), "NEXT", true);
        return parseNative(response, videoId);
    }

    static Native parseNative(JSONObject response, String videoId) {
        List<JSONObject> rows = new ArrayList<>();
        collect(response.opt("contents"), "playlistPanelVideoRenderer", rows, 45, 0);
        Recording track = null;
        for (JSONObject row : rows) {
            if (videoId.equals(row.optString("videoId"))) {
                track = panelVideo(row);
                break;
            }
        }
        List<Recording> counterparts = new ArrayList<>();
        List<JSONObject> wrappers = new ArrayList<>();
        collect(response.opt("contents"), "playlistPanelVideoWrapperRenderer", wrappers, 24, 0);
        for (JSONObject wrapper : wrappers) {
            JSONObject primary = child(child(wrapper, "primaryRenderer"), "playlistPanelVideoRenderer");
            JSONArray counterpart = wrapper.optJSONArray("counterpart");
            if (counterpart == null) continue;
            List<JSONObject> group = new ArrayList<>();
            group.add(primary);
            for (int i = 0; i < Math.min(counterpart.length(), 4); i++) {
                group.add(child(child(counterpart.optJSONObject(i), "counterpartRenderer"), "playlistPanelVideoRenderer"));
            }
            if (group.stream().noneMatch(row -> row != null && videoId.equals(row.optString("videoId")))) continue;
            for (JSONObject row : group) {
                if (row == null) continue;
                if (videoId.equals(row.optString("videoId"))) {
                    if (track == null) track = panelVideo(row);
                } else {
                    counterparts.add(panelVideo(row));
                }
            }
            break;
        }

        // Only decode song IDs from an official album endpoint, the same ABI used by PlayAlbumSongs.
        JSONObject watch = child(child(response, "currentVideoEndpoint"), "watchEndpoint");
        if (watch != null && track != null && videoId.equals(watch.optString("videoId"))
                && watch.optString("playlistId").startsWith(PlayAlbumSongsPatch.YOUTUBE_MUSIC_ALBUM_PREFIX)) {
            String id = PlayAlbumSongsPatch.songVideoIdOfParams(watch.optString("params"));
            if (VideoInformation.isVideoId(id)) {
                counterparts.add(new Recording(id, track.title(), track.artists(), track.album(),
                        track.albumId(), "", "", false, AUDIO_TYPE, 0, true));
            }
        }
        return new Native(track, counterparts);
    }

    @Override
    public List<Recording> search(Source source, String query, Direction direction) throws IOException, JSONException {
        if (query.trim().isEmpty()) return List.of();
        JSONObject payload = new JSONObject().put("query", query);
        var client = switch (source) {
            case MORPHE -> Client.ANDROID_MUSIC;
            case MUSIC -> Client.WEB_REMIX;
            case YOUTUBE -> Client.WEB;
        };
        if (source == Source.MUSIC && direction == Direction.AUDIO) payload.put("params", SONGS_FILTER);
        JSONObject response = request(source == Source.YOUTUBE ? WEB_SEARCH : SEARCH_URL, client, payload, source.name(), true);
        return parseSearch(response, source);
    }

    static List<Recording> parseSearch(JSONObject response, Source source) {
        List<Recording> results = new ArrayList<>();
        List<JSONObject> rows = new ArrayList<>();
        Object contents = response.opt("contents");
        if (source == Source.YOUTUBE) {
            collect(contents, "videoRenderer", rows, MAX_MUSIC_RESULTS, 0);
            for (JSONObject row : rows) results.add(youtubeVideo(row));
        } else {
            collect(contents, "musicResponsiveListItemRenderer", rows, MAX_MUSIC_RESULTS, 0);
            for (JSONObject row : rows) results.add(musicSearchRow(row));
            rows.clear();
            collect(contents, "musicCardShelfRenderer", rows, 2, 0);
            for (JSONObject card : rows) {
                JSONObject endpoint = child(child(card, "onTap"), "watchEndpoint");
                if (endpoint == null) endpoint = overlayEndpoint(card.optJSONObject("thumbnailOverlay"));
                if (endpoint != null) {
                    results.add(withByline(endpoint.optString("videoId"), text(card.optJSONObject("title")),
                            card.optJSONObject("subtitle"), "", endpoint));
                }
            }
        }
        return results;
    }

    @Override
    public Playback playback(String videoId, boolean source) throws IOException, JSONException {
        JSONObject response = request(INNERTUBE_URL + "player" + INNERTUBE_KEY_QUERY, Client.ANDROID_MUSIC,
                new JSONObject().put("videoId", videoId), source ? "SOURCE_PLAYER" : "PLAYER", source);
        JSONObject status = response.optJSONObject("playabilityStatus");
        JSONObject details = response.optJSONObject("videoDetails");
        Recording recording = null;
        if (details != null && videoId.equals(details.optString("videoId"))) {
            JSONObject micro = child(child(response, "microformat"), "playerMicroformatRenderer");
            long seconds = details.optLong("lengthSeconds", 0);
            recording = new Recording(videoId, details.optString("title"), List.of(), "", "",
                    details.optString("author"), details.optString("channelId"), false,
                    knownType(details.optString("musicVideoType")), playbackDuration(response, seconds),
                    micro != null && "Music".equalsIgnoreCase(micro.optString("category")));
        }
        if ("OK".equals(status.optString("status")) && recording == null) {
            throw new RequestFailure(Status.METADATA_MISSING);
        }
        return new Playback(EnableAudioVideoSwitchPatch.isPlayableResponse(videoId, response), recording);
    }

    private JSONObject request(String url, Client client, JSONObject payload, String stage, boolean discovery)
            throws IOException, JSONException {
        if (requests >= MAX_REQUESTS || Thread.currentThread().isInterrupted()) {
            throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        }
        long start = System.nanoTime();
        long phaseDeadline = switch (stage) {
            case "NEXT", "SOURCE_PLAYER" -> startedNanos + TimeUnit.MILLISECONDS.toNanos(SOURCE_TIMEOUT_MS);
            case "MORPHE" -> discoveryDeadline - TimeUnit.MILLISECONDS.toNanos(2 * RESERVED_DISCOVERY_MS);
            case "MUSIC" -> discoveryDeadline - TimeUnit.MILLISECONDS.toNanos(RESERVED_DISCOVERY_MS);
            default -> discovery ? discoveryDeadline : deadlineNanos;
        };
        if (start >= phaseDeadline) throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        long requestDeadline = Math.min(phaseDeadline, start + TimeUnit.MILLISECONDS.toNanos(REQUEST_TIMEOUT_MS));
        int timeout = remainingMillis(requestDeadline, phaseDeadline);
        requests++;
        if (!discovery) verificationRequests++;
        String version = switch (client) {
            case ANDROID_MUSIC -> APP_VERSION;
            case WEB_REMIX -> webVersion("1");
            case WEB -> webVersion("2");
        };
        JSONObject context = new JSONObject()
                .put("clientName", client.name())
                .put("clientVersion", version)
                .put("hl", locale.getLanguage().isEmpty() ? "en" : locale.getLanguage())
                .put("gl", locale.getCountry().isEmpty() ? "US" : locale.getCountry());
        if (client == Client.ANDROID_MUSIC) context.put("androidSdkVersion", 34);
        byte[] body = payload.put("context", new JSONObject().put("client", context))
                .toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = null;
        int http = 0;
        String error = "";
        String contentType = "unknown";
        int[] bytesRead = {0};
        try {
            connection = Requester.openConnection(url);
            connection.setConnectTimeout(Math.min(CONNECT_TIMEOUT_MS, timeout));
            connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, timeout));
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("User-Agent", client == Client.ANDROID_MUSIC ? APP_AGENT : "Mozilla/5.0");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, remainingMillis(requestDeadline, phaseDeadline)));
            http = connection.getResponseCode();
            contentType = safeContentType(connection.getContentType());
            if (http != HttpURLConnection.HTTP_OK) throw new RequestFailure(Status.HTTP_ERROR);
            try (InputStream input = connection.getInputStream()) {
                return readResponse(input, stage, bytesRead,
                        () -> remainingMillis(requestDeadline, phaseDeadline));
            }
        } catch (IOException ex) {
            error = ex instanceof RequestFailure failure ? failure.status.name() : ex.getClass().getSimpleName();
            throw ex;
        } finally {
            if (connection != null) connection.disconnect();
            int status = http;
            String failure = error;
            String mime = contentType;
            EnableAudioVideoSwitchPatch.debug(operation, () -> stage + " client=" + client + " version=" + version
                    + " http=" + status + " contentType=" + mime + " bytesRead=" + bytesRead[0]
                    + " error=" + (failure.isEmpty() ? "none" : failure)
                    + " elapsedMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    + " requestsRemaining=" + (MAX_REQUESTS - requests)
                    + " timeRemainingMs=" + Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())));
        }
    }

    @FunctionalInterface
    interface ReadDeadline {
        void check() throws IOException;
    }

    static JSONObject readResponse(InputStream input, String stage, int[] bytesRead, ReadDeadline deadline)
            throws IOException {
        boolean player = "PLAYER".equals(stage) || "SOURCE_PLAYER".equals(stage);
        int limit = Source.MORPHE.name().equals(stage) ? MAX_MORPHE_SEARCH_BYTES : MAX_BODY_BYTES;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(8192);
        byte[] chunk = new byte[8192];
        while (true) {
            deadline.check();
            int count = input.read(chunk, 0, Math.min(chunk.length, limit + 1 - bytesRead[0]));
            if (count == -1) break;
            bytesRead[0] += count;
            if (bytesRead[0] > limit) throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
            buffer.write(chunk, 0, count);
        }
        deadline.check();

        Object parsed;
        try {
            String body = buffer.toString(StandardCharsets.UTF_8.name());
            JSONTokener json = new JSONTokener(body);
            char first = json.nextClean();
            if (first != '{' && first != '[' && first != '"'
                    && !body.trim().matches("true|false|null|-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")) {
                throw new RequestFailure(Status.INVALID_JSON);
            }
            json.back();
            parsed = json.nextValue();
            if (json.nextClean() != 0) throw new RequestFailure(Status.INVALID_JSON);
        } catch (JSONException ex) {
            throw new RequestFailure(Status.INVALID_JSON);
        }
        if (!(parsed instanceof JSONObject response)) throw new RequestFailure(Status.SCHEMA_ERROR);
        if (player) {
            JSONObject playability = response.optJSONObject("playabilityStatus");
            if (playability == null || playability.optString("status").isEmpty()) {
                throw new RequestFailure(Status.SCHEMA_ERROR);
            }
        } else if (!(response.opt("contents") instanceof JSONObject)
                && !(response.opt("contents") instanceof JSONArray)) {
            throw new RequestFailure(Status.SCHEMA_ERROR);
        }
        deadline.check();
        return response;
    }

    static String safeContentType(@Nullable String header) {
        if (header == null) return "unknown";
        int separator = header.indexOf(';');
        String mime = (separator < 0 ? header : header.substring(0, separator)).trim().toLowerCase(Locale.ROOT);
        return mime.matches("[a-z0-9!#$&^_.+-]{1,50}/[a-z0-9!#$&^_.+-]{1,75}") ? mime : "unknown";
    }

    private String webVersion(String major) {
        String usableDate = date.compareTo("20260914") < 0 ? "20260914" : date;
        return major + "." + usableDate + ".01.00";
    }

    private int remainingMillis(long requestDeadline, long phaseDeadline) throws IOException {
        long now = System.nanoTime();
        if (!current.ok()) throw new RequestFailure(Status.CANCELLED);
        if (now >= phaseDeadline) throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        if (now >= requestDeadline) throw new SocketTimeoutException("Audio/video request timed out");
        return (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(requestDeadline - now));
    }

    private static Recording panelVideo(JSONObject row) {
        JSONObject endpoint = child(child(row, "navigationEndpoint"), "watchEndpoint");
        return withByline(row.optString("videoId"), text(row.optJSONObject("title")),
                row.optJSONObject("longBylineText"), text(row.optJSONObject("lengthText")), endpoint);
    }

    private static Recording musicSearchRow(JSONObject row) {
        JSONArray columns = row.optJSONArray("flexColumns");
        JSONObject title = column(columns, 0, "musicResponsiveListItemFlexColumnRenderer");
        JSONObject byline = column(columns, 1, "musicResponsiveListItemFlexColumnRenderer");
        JSONArray titleRuns = title == null ? null : title.optJSONArray("runs");
        JSONObject endpoint = titleRuns == null ? null
                : child(child(titleRuns.optJSONObject(0), "navigationEndpoint"), "watchEndpoint");
        if (endpoint == null) endpoint = child(child(row, "navigationEndpoint"), "watchEndpoint");
        if (endpoint == null) endpoint = overlayEndpoint(row.optJSONObject("overlay"));
        JSONObject item = row.optJSONObject("playlistItemData");
        String id = endpoint == null ? (item == null ? "" : item.optString("videoId"))
                : endpoint.optString("videoId");
        String length = text(column(row.optJSONArray("fixedColumns"), 0, "musicResponsiveListItemFixedColumnRenderer"));
        return withByline(id, text(title), byline, length, endpoint);
    }

    @Nullable
    private static JSONObject overlayEndpoint(@Nullable JSONObject root) {
        JSONObject overlay = child(root, "musicItemThumbnailOverlayRenderer");
        JSONObject button = child(child(overlay, "content"), "musicPlayButtonRenderer");
        return child(child(button, "playNavigationEndpoint"), "watchEndpoint");
    }

    private static Recording withByline(String id, String title, @Nullable JSONObject byline, String length,
                                        @Nullable JSONObject endpoint) {
        JSONArray runs = byline == null ? null : byline.optJSONArray("runs");
        List<Artist> artists = new ArrayList<>();
        String album = "";
        String albumId = "";
        String channel = "";
        String channelId = "";
        long duration = parseDuration(length);
        for (int i = 0; runs != null && i < Math.min(runs.length(), 25); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run == null) continue;
            String value = run.optString("text");
            JSONObject browse = child(child(run, "navigationEndpoint"), "browseEndpoint");
            JSONObject config = child(child(browse, "browseEndpointContextSupportedConfigs"), "browseEndpointContextMusicConfig");
            String pageType = config == null ? "" : config.optString("pageType");
            String browseId = browse == null ? "" : browse.optString("browseId");
            if ("MUSIC_PAGE_TYPE_ARTIST".equals(pageType)) {
                artists.add(new Artist(value, browseId));
            } else if (channelId.isEmpty() && ("MUSIC_PAGE_TYPE_USER_CHANNEL".equals(pageType)
                    || pageType.isEmpty() && browseId.startsWith("UC"))) {
                channel = value;
                channelId = browseId;
            } else if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType) || pageType.isEmpty() && browseId.startsWith("MPREb")) {
                album = value;
                albumId = browseId;
            } else if (duration == 0) {
                duration = parseDuration(value);
            }
        }
        String type = endpoint == null ? "" : knownType(EnableAudioVideoSwitchPatch.musicVideoType(endpoint));
        return new Recording(id, title, List.copyOf(artists), album, albumId, channel, channelId, false,
                type, duration, AudioVideoSearch.isMusicType(type));
    }

    private static Recording youtubeVideo(JSONObject row) {
        JSONObject owner = row.optJSONObject("ownerText");
        JSONArray runs = owner == null ? null : owner.optJSONArray("runs");
        JSONObject browse = runs == null ? null : child(child(runs.optJSONObject(0), "navigationEndpoint"), "browseEndpoint");
        boolean verified = false;
        JSONArray badges = row.optJSONArray("ownerBadges");
        for (int i = 0; badges != null && i < Math.min(badges.length(), 8); i++) {
            JSONObject badge = child(badges.optJSONObject(i), "metadataBadgeRenderer");
            if (badge != null) {
                String style = badge.optString("style");
                verified |= "BADGE_STYLE_TYPE_VERIFIED_ARTIST".equals(style);
            }
        }
        return new Recording(row.optString("videoId"), text(row.optJSONObject("title")), List.of(), "", "",
                text(owner), browse == null ? "" : browse.optString("browseId"), verified, "",
                parseDuration(text(row.optJSONObject("lengthText"))), false);
    }

    private static String knownType(String type) {
        return "MUSIC_VIDEO_TYPE_UNKNOWN".equals(type) ? "" : type;
    }

    @Nullable
    private static JSONObject column(@Nullable JSONArray columns, int index, String renderer) {
        return columns == null ? null : child(child(columns.optJSONObject(index), renderer), "text");
    }

    @Nullable
    private static JSONObject child(@Nullable JSONObject object, String name) {
        return object == null ? null : object.optJSONObject(name);
    }

    private static String text(@Nullable JSONObject object) {
        if (object == null) return "";
        String simple = object.optString("simpleText");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = object.optJSONArray("runs");
        StringBuilder output = new StringBuilder();
        for (int i = 0; runs != null && i < Math.min(runs.length(), 25); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) output.append(run.optString("text"));
        }
        return output.toString();
    }

    private static long parseDuration(String text) {
        String[] segments = text.trim().split(":", -1);
        if (segments.length < 2 || segments.length > 3) return 0;
        long total = 0;
        for (int i = 0; i < segments.length; i++) {
            if (!segments[i].matches("\\p{Nd}{1,3}")) return 0;
            int value = Integer.parseInt(segments[i]);
            if (i > 0 && value >= 60) return 0;
            total = total * 60 + value;
        }
        return toMilliseconds(total);
    }

    private static long toMilliseconds(long seconds) {
        return seconds > 0 && seconds < 86_400 ? seconds * 1_000 : 0;
    }

    private static long playbackDuration(JSONObject response, long seconds) {
        JSONObject streaming = response.optJSONObject("streamingData");
        JSONArray formats = streaming == null ? null : streaming.optJSONArray("adaptiveFormats");
        long basicDuration = toMilliseconds(seconds);
        for (int i = 0; formats != null && i < Math.min(formats.length(), 80); i++) {
            JSONObject format = formats.optJSONObject(i);
            if (format == null || !format.optString("mimeType").startsWith("audio/")) continue;
            long precise = format.optLong("approxDurationMs", 0);
            if (precise > 0 && precise < 86_400_000
                    && (basicDuration == 0 || Math.abs(basicDuration - precise) <= 1_000)) return precise;
        }
        return basicDuration;
    }

    private static void collect(@Nullable Object node, String key, List<JSONObject> output, int limit, int depth) {
        if (depth > MAX_DEPTH || output.size() >= limit) return;
        if (node instanceof JSONObject object) {
            JSONObject renderer = object.optJSONObject(key);
            if (renderer != null) {
                output.add(renderer);
                return;
            }
            for (Iterator<String> names = object.keys(); names.hasNext() && output.size() < limit; ) {
                collect(object.opt(names.next()), key, output, limit, depth + 1);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length() && output.size() < limit; i++) {
                collect(array.opt(i), key, output, limit, depth + 1);
            }
        }
    }
}
