/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
    // Limit bytes processed, independently of the small projection retained in memory.
    static final int MAX_MORPHE_SCAN_BYTES = 8 * MAX_BODY_BYTES;
    private static final int MAX_MORPHE_DEPTH = 32;
    private static final int MAX_PROJECTED_NODES = 2_000;
    private static final int MAX_TOKEN_CHARS = 2_048;
    private static final int MAX_RETAINED_CHARS = 48 * 1_024;
    private static final Set<String> MORPHE_FIELDS = Set.of(
            "flexColumns", "fixedColumns", "musicResponsiveListItemFlexColumnRenderer",
            "musicResponsiveListItemFixedColumnRenderer", "text", "simpleText", "runs", "navigationEndpoint",
            "watchEndpoint", "playlistItemData", "videoId", "overlay", "musicItemThumbnailOverlayRenderer",
            "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "title", "subtitle", "onTap",
            "thumbnailOverlay", "browseEndpoint", "browseId", "browseEndpointContextSupportedConfigs",
            "browseEndpointContextMusicConfig", "pageType", "watchEndpointMusicSupportedConfigs",
            "watchEndpointMusicConfig", "musicVideoType");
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
        return requestPlayback(videoId, source ? "SOURCE_PLAYER" : "PLAYER");
    }

    @Override
    public Playback cachedPlayback(String videoId) throws IOException, JSONException {
        return requestPlayback(videoId, "CACHE_PLAYER");
    }

    private Playback requestPlayback(String videoId, String stage) throws IOException, JSONException {
        JSONObject response = request(INNERTUBE_URL + "player" + INNERTUBE_KEY_QUERY, Client.ANDROID_MUSIC,
                new JSONObject().put("videoId", videoId), stage, "SOURCE_PLAYER".equals(stage));
        return parsePlayback(response, videoId, operation);
    }

    static Playback parsePlayback(JSONObject response, String videoId, long operation) throws RequestFailure {
        JSONObject status = response.optJSONObject("playabilityStatus");
        String value = status == null ? "" : status.optString("status", "");
        String code = switch (value) {
            case "OK", "ERROR", "UNPLAYABLE", "LOGIN_REQUIRED", "AGE_CHECK_REQUIRED",
                    "CONTENT_CHECK_REQUIRED", "LIVE_STREAM_OFFLINE" -> value;
            default -> "UNKNOWN";
        };
        String reason = playbackReason(status);
        EnableAudioVideoSwitchPatch.debug(operation, () -> "PLAYER id=" + videoId
                + " playabilityStatus=" + code + " reason=" + reason);
        switch (code) {
            case "OK" -> { }
            case "LOGIN_REQUIRED", "AGE_CHECK_REQUIRED", "CONTENT_CHECK_REQUIRED", "LIVE_STREAM_OFFLINE", "UNPLAYABLE" -> {
                if ("client_unsupported".equals(reason) || "embedding_denied".equals(reason)) {
                    throw new RequestFailure(Status.CLIENT_ERROR);
                }
                return new Playback(false, null);
            }
            case "ERROR" -> throw new RequestFailure("unavailable".equals(reason)
                    || "private".equals(reason) || "region_denied".equals(reason)
                    ? Status.UNPLAYABLE : Status.CLIENT_ERROR);
            default -> throw new RequestFailure(Status.SCHEMA_ERROR);
        }

        JSONObject details = response.optJSONObject("videoDetails");
        if (details == null || details.optString("videoId").isEmpty()) {
            throw new RequestFailure(Status.METADATA_MISSING);
        }
        if (!videoId.equals(details.optString("videoId"))) throw new RequestFailure(Status.SCHEMA_ERROR);
        if (!EnableAudioVideoSwitchPatch.isPlayableResponse(videoId, response)) return new Playback(false, null);
        JSONObject micro = child(child(response, "microformat"), "playerMicroformatRenderer");
        Recording recording = new Recording(videoId, details.optString("title"), List.of(), "", "",
                details.optString("author"), details.optString("channelId"), false,
                knownType(details.optString("musicVideoType")), playbackDuration(response, details.optLong("lengthSeconds", 0)),
                micro != null && "Music".equalsIgnoreCase(micro.optString("category")));
        return new Playback(true, recording);
    }

    // Categorize the reason without ever writing arbitrary server text or URLs to Logcat.
    private static String playbackReason(@Nullable JSONObject status) {
        if (status == null) return "missing";
        JSONObject screen = child(child(status, "errorScreen"), "playerErrorMessageRenderer");
        String reason = (status.optString("reason") + " " + text(child(screen, "reason"))
                + " " + text(child(screen, "subreason"))).toLowerCase(Locale.ROOT);
        if (reason.contains("latest version") || reason.contains("not available on this app")
                || reason.contains("not supported on this app") || reason.contains("watch on youtube")) {
            return "client_unsupported";
        }
        if (reason.contains("embedded") || reason.contains("embedding")) return "embedding_denied";
        if (reason.contains("country") || reason.contains("region")) return "region_denied";
        if (reason.contains("private")) return "private";
        if (reason.contains("sign in") || reason.contains("log in")) return "sign_in_required";
        if (reason.contains("age-restricted") || reason.contains("confirm your age")) return "age_restricted";
        if (reason.contains("video unavailable") || reason.contains("video is unavailable")
                || reason.contains("removed")) return "unavailable";
        return reason.isBlank() ? "missing" : "other";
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
        long requestLimit = "CACHE_PLAYER".equals(stage) ? 650 : REQUEST_TIMEOUT_MS;
        long requestDeadline = Math.min(phaseDeadline, start + TimeUnit.MILLISECONDS.toNanos(requestLimit));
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
            HttpURLConnection activeConnection = connection;
            try (InputStream input = connection.getInputStream()) {
                return readResponse(input, stage, bytesRead,
                        () -> connectionReadDeadline(activeConnection, requestDeadline, phaseDeadline));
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

    private void connectionReadDeadline(HttpURLConnection connection, long requestDeadline, long phaseDeadline)
            throws IOException {
        connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, remainingMillis(requestDeadline, phaseDeadline)));
    }

    @FunctionalInterface
    interface ReadDeadline {
        void check() throws IOException;
    }

    static JSONObject readResponse(InputStream input, String stage, int[] bytesRead, ReadDeadline deadline)
            throws IOException {
        if (Source.MORPHE.name().equals(stage)) return new MorpheProjection(input, bytesRead, deadline).read();
        boolean player = stage.endsWith("PLAYER");
        int limit = MAX_BODY_BYTES;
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

    /** Project only music rows and the fields consumed by the existing search decoder. */
    private static final class MorpheProjection {
        private final JsonReader json;
        private final ProjectionReader characters;
        private final ReadDeadline deadline;
        private final JSONArray rows = new JSONArray();
        private int listCount;
        private int cardCount;
        private int retainedNodes;
        private int retainedChars;

        MorpheProjection(InputStream input, int[] bytesRead, ReadDeadline deadline) {
            InputStream bounded = new FilterInputStream(input) {
                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    deadline.check();
                    int count = in.read(buffer, offset, Math.min(length, MAX_MORPHE_SCAN_BYTES + 1 - bytesRead[0]));
                    if (count > 0 && (bytesRead[0] += count) > MAX_MORPHE_SCAN_BYTES) {
                        throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
                    }
                    return count;
                }
            };
            this.characters = new ProjectionReader(new InputStreamReader(bounded, StandardCharsets.UTF_8.newDecoder()));
            this.json = new JsonReader(characters);
            this.json.setStrictness(Strictness.STRICT);
            this.deadline = deadline;
        }

        JSONObject read() throws IOException {
            try {
                if (json.peek() != JsonToken.BEGIN_OBJECT) throw new RequestFailure(Status.SCHEMA_ERROR);
                json.beginObject();
                boolean contents = false;
                while (json.hasNext()) {
                    String name = name();
                    if ("contents".equals(name) && (json.peek() == JsonToken.BEGIN_OBJECT
                            || json.peek() == JsonToken.BEGIN_ARRAY)) {
                        contents = true;
                        scan(1, true);
                    } else {
                        scan(1, false);
                    }
                }
                json.endObject();
                if (json.peek() != JsonToken.END_DOCUMENT) throw new RequestFailure(Status.INVALID_JSON);
                if (!contents) throw new RequestFailure(Status.SCHEMA_ERROR);
                deadline.check();
                return new JSONObject().put("contents", rows);
            } catch (MalformedJsonException | EOFException | CharacterCodingException | JSONException ex) {
                throw new RequestFailure(Status.INVALID_JSON);
            }
        }

        private String name() throws IOException {
            characters.limitToken();
            try {
                return json.nextName();
            } finally {
                characters.releaseToken();
            }
        }

        private void checkDepth(int depth) throws IOException {
            if (depth > MAX_MORPHE_DEPTH) throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
        }

        private void scan(int depth, boolean discover) throws IOException, JSONException {
            checkDepth(depth);
            switch (json.peek()) {
                case BEGIN_OBJECT -> {
                    json.beginObject();
                    while (json.hasNext()) {
                        if (!discover) {
                            json.skipValue(); // Skip NAME, then check the depth of its value.
                            scan(depth + 1, false);
                            continue;
                        }
                        String field = name();
                        boolean list = "musicResponsiveListItemRenderer".equals(field);
                        boolean card = "musicCardShelfRenderer".equals(field);
                        if ((list && listCount < MAX_MUSIC_RESULTS || card && cardCount < 2)
                                && json.peek() == JsonToken.BEGIN_OBJECT) {
                            rows.put(new JSONObject().put(field, project(depth + 1)));
                            if (list) listCount++;
                            else cardCount++;
                        } else {
                            scan(depth + 1, listCount < MAX_MUSIC_RESULTS || cardCount < 2);
                        }
                    }
                    json.endObject();
                }
                case BEGIN_ARRAY -> {
                    json.beginArray();
                    while (json.hasNext()) scan(depth + 1, discover);
                    json.endArray();
                }
                default -> json.skipValue();
            }
        }

        private Object project(int depth) throws IOException, JSONException {
            checkDepth(depth);
            if (++retainedNodes > MAX_PROJECTED_NODES) throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
            return switch (json.peek()) {
                case BEGIN_OBJECT -> {
                    JSONObject object = new JSONObject();
                    json.beginObject();
                    while (json.hasNext()) {
                        String field = name();
                        if (MORPHE_FIELDS.contains(field)) object.put(field, project(depth + 1));
                        else scan(depth + 1, false);
                    }
                    json.endObject();
                    yield object;
                }
                case BEGIN_ARRAY -> {
                    JSONArray array = new JSONArray();
                    json.beginArray();
                    while (json.hasNext()) {
                        if (array.length() < 25) array.put(project(depth + 1));
                        else scan(depth + 1, false);
                    }
                    json.endArray();
                    yield array;
                }
                case STRING -> {
                    characters.limitToken();
                    try {
                        String value = json.nextString();
                        if (value.length() > MAX_TOKEN_CHARS || (retainedChars += value.length()) > MAX_RETAINED_CHARS) {
                            throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
                        }
                        yield value;
                    } finally {
                        characters.releaseToken();
                    }
                }
                default -> {
                    json.skipValue();
                    yield JSONObject.NULL;
                }
            };
        }
    }

    /** Bound allocations in JsonReader.nextName/nextString even for hostile tokens. */
    private static final class ProjectionReader extends FilterReader {
        private int remaining = -1;

        ProjectionReader(InputStreamReader input) {
            super(input);
        }

        void limitToken() {
            remaining = MAX_TOKEN_CHARS * 6; // Allow JSON escapes in the wire representation.
        }

        void releaseToken() {
            remaining = -1;
        }

        @Override
        public int read(char[] buffer, int offset, int length) throws IOException {
            if (remaining == 0) throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
            int count = super.read(buffer, offset, remaining < 0 ? length : Math.min(length, remaining));
            if (remaining >= 0 && count > 0) remaining -= count;
            return count;
        }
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
