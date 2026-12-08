/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_ADD_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_CAIRO_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_DOWNLOAD_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.OFFLINE_REMOVE_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.SPEED_1X_VALUE;
import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.YT_FILL_DOWNLOAD_24_VALUE;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.AdapterView;
import android.widget.ListAdapter;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;
import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuCommand;
import app.morphe.extension.shared.innertube.Menu.MenuElementCommand;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;

/**
 * Routes playback speed controls in the player to the same sheet.
 */
@SuppressWarnings("unused")
public final class PlaybackSpeedMenuPatch {
    private static final ByteArrayFilterGroup LITHO_DOWNLOAD_ICONS = new ByteArrayFilterGroup(
            null, "yt_outline_download", "yt_outline_experimental_download", "yt_fill_download");

    private static final ByteArrayFilterGroup LITHO_DOWNLOADED_ICONS =
            new ByteArrayFilterGroup(null, "yt_fill_downloaded", "yt_outline_downloaded");

    private PlaybackSpeedMenuPatch() {
    }

    /** Injection point. Creates the local row for the player menu. */
    @Nullable
    public static byte[] getPlaybackSpeedMenuItem(List<?> items) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return null;

        try {
            int anchor = -1;
            for (int i = 0; i < items.size(); i++) {
                MenuItem item = readItem(items.get(i));
                if (item == null) continue;
                if (item.getMenuNavigationItemRenderer().getMorphePlaybackSpeed()) return null;
                if (anchor < 0 && downloadKind(item) != null) anchor = i;
            }
            if (anchor < 0) {
                Logger.printDebug(() -> "Playback speed menu: no download anchor in " + items.size() + " rows");
                return null;
            }
            return MenuItem.newBuilder()
                    .setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                            .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder()
                                    .setText(str("morphe_music_playback_speed_sheet_title"))))
                            .setIcon(MenuIcon.newBuilder().setIconType(SPEED_1X_VALUE))
                            .setMorphePlaybackSpeed(true))
                    .build()
                    .toByteArray();
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not prepare playback speed menu item", ex);
            return null;
        }
    }

    /** Injection point. Adds our row only when a native download row is present. */
    public static List<?> addPlaybackSpeedMenuItem(List<?> items, Object item) {
        return placeSpeedItem(items, item, "build");
    }

    /** Injection point. Checks the final renderer list before the app starts binding rows. */
    public static List<?> positionPlaybackSpeedItem(List<?> items, String route) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return items;
        return placeSpeedItem(items, null, route);
    }

    private static List<?> placeSpeedItem(List<?> items, @Nullable Object candidate, String route) {
        int oldSpeed = -1;
        int anchor = -1;
        ArrayList<Object> updated = new ArrayList<>(items.size());
        Object speed = candidate;
        for (int i = 0; i < items.size(); i++) {
            Object row = items.get(i);
            MenuItem item = readItem(row);
            if (item != null && item.getMenuNavigationItemRenderer().getMorphePlaybackSpeed()) {
                if (oldSpeed < 0) {
                    oldSpeed = i;
                    speed = row;
                }
                continue;
            }
            if (anchor < 0 && item != null && downloadKind(item) != null) anchor = updated.size();
            updated.add(row);
        }
        if (speed == null) return items;

        int target = anchor < 0 ? -1 : anchor + 1;
        if (target >= 0) updated.add(target, speed);
        logOrder(route + "/input", items, anchor, oldSpeed, target, -1);
        logOrder(route + "/output", updated, anchor, oldSpeed, target, target);
        return updated;
    }

    @Nullable
    private static MenuItem readItem(Object item) {
        try {
            return item instanceof MessageLite message ? MenuItem.parseFrom(message.toByteArray()) : null;
        } catch (InvalidProtocolBufferException ex) {
            Logger.printDebug(() -> "Playback speed menu: unreadable row " + rowId(item));
            return null;
        }
    }

    @Nullable
    private static String downloadKind(MenuItem item) {
        if (item.hasLithoMenuItemRenderer()) {
            byte[] element = item.getLithoMenuItemRenderer().toByteArray();
            if (LITHO_DOWNLOADED_ICONS.check(element).isFiltered()) return "litho-downloaded-icon";
            if (LITHO_DOWNLOAD_ICONS.check(element).isFiltered()) return "litho-icon";
            return null;
        }

        var nav = item.getMenuNavigationItemRenderer();
        if (nav.getMorpheExportAll() || nav.hasMorpheExportVideoId()
                || nav.hasMorpheExportPlaylistId() || nav.getMorpheSmartLoudness()
                || nav.getMorphePlaybackSpeed()) return null;
        var service = item.getMenuServiceItemRenderer();
        var toggle = item.getToggleMenuServiceItemRenderer();
        var conditionalNav = item.getConditionalNavigationItemRenderer();
        var conditionalService = item.getConditionalServiceItemRenderer();
        var actionRow = item.getActionRowRenderer();
        var statefulRow = item.getStatefulRowRenderer();
        if (isDownloadCommand(nav.getNavigationEndpoint(), 2)
                || isDownloadCommand(service.getServiceEndpoint(), 2)
                || isDownloadCommand(toggle.getDefaultServiceEndpoint(), 2)
                || isDownloadCommand(toggle.getToggledServiceEndpoint(), 2)
                || isDownloadCommand(conditionalNav.getNavigationEndpoint(), 2)
                || isDownloadCommand(conditionalService.getServiceEndpoint(), 2)
                || isDownloadCommand(actionRow.getCommand(), 2)
                || isDownloadCommand(statefulRow.getCommand(), 2)) return "native-command";

        if (isDownloadIcon(nav.getIcon().getIconType())
                || isDownloadIcon(service.getIcon().getIconType())
                || isDownloadIcon(toggle.getDefaultIcon().getIconType())
                || isDownloadIcon(toggle.getToggledIcon().getIconType())
                || isDownloadIcon(conditionalNav.getIcon().getIconType())
                || isDownloadIcon(conditionalService.getIcon().getIconType())
                || isDownloadIcon(actionRow.getIcon().getIconType())
                || isDownloadIcon(statefulRow.getDefaultIcon().getIconType())
                || isDownloadIcon(statefulRow.getToggledIcon().getIconType())) return "native-icon";

        return null;
    }

    private static boolean isDownloadCommand(MenuCommand command, int remaining) {
        if (command.hasOfflineVideoEndpoint() || command.hasOfflineUpsellEndpoint()
                || command.hasOfflineDownloadAction()) return true;
        return remaining > 0 && command.hasElementCommand()
                && isDownloadElementCommand(command.getElementCommand(), remaining - 1);
    }

    private static boolean isDownloadElementCommand(MenuElementCommand command, int remaining) {
        if (command.hasInnertubeCommand() && isDownloadCommand(command.getInnertubeCommand(), remaining)) return true;
        if (remaining > 0) {
            for (MenuElementCommand child : command.getCommandSequence().getCommandsList()) {
                if (isDownloadElementCommand(child, remaining - 1)) return true;
            }
            for (MenuElementCommand child : command.getCommandBatch().getCommandsList()) {
                if (isDownloadElementCommand(child, remaining - 1)) return true;
            }
        }
        return false;
    }

    private static boolean isDownloadIcon(int icon) {
        return switch (icon) {
            case OFFLINE_DOWNLOAD_VALUE, OFFLINE_DOWNLOAD_CAIRO_VALUE, OFFLINE_ADD_VALUE,
                    OFFLINE_DOWNLOAD_COMPLETE_FILL_VALUE, OFFLINE_REMOVE_VALUE, YT_FILL_DOWNLOAD_24_VALUE -> true;
            default -> false;
        };
    }

    private static String rowId(Object row) {
        return row == null ? "null" : row.getClass().getSimpleName()
                + '@' + Integer.toHexString(System.identityHashCode(row));
    }

    private static String fields(Object row) {
        if (!(row instanceof MessageLite message)) return "-";
        var fields = new ArrayList<Integer>();
        CodedInputStream input = CodedInputStream.newInstance(message.toByteArray());
        try {
            for (int tag = input.readTag(); tag != 0; tag = input.readTag()) {
                fields.add(WireFormat.getTagFieldNumber(tag));
                if (!input.skipField(tag)) break;
            }
        } catch (IOException ex) {
            return fields + "?";
        }
        return fields.toString();
    }

    private static String describeRow(Object row) {
        MenuItem item = readItem(row);
        if (item == null) return rowId(row) + "/fields=" + fields(row);
        var nav = item.getMenuNavigationItemRenderer();
        var service = item.getMenuServiceItemRenderer();
        var toggle = item.getToggleMenuServiceItemRenderer();
        var conditionalNav = item.getConditionalNavigationItemRenderer();
        var conditionalService = item.getConditionalServiceItemRenderer();
        String kind = nav.getMorphePlaybackSpeed() ? "speed" : nav.getMorpheSmartLoudness() ? "loudness"
                : downloadKind(item);
        return rowId(row) + "/kind=" + (kind == null ? "other" : kind) + "/fields=" + fields(row)
                + "/icons=" + nav.getIcon().getIconType() + "," + service.getIcon().getIconType() + ","
                + toggle.getDefaultIcon().getIconType() + "," + toggle.getToggledIcon().getIconType() + ","
                + conditionalNav.getIcon().getIconType() + "," + conditionalService.getIcon().getIconType()
                + "/commands=" + fields(nav.getNavigationEndpoint()) + fields(service.getServiceEndpoint())
                + fields(toggle.getDefaultServiceEndpoint()) + fields(toggle.getToggledServiceEndpoint())
                + fields(conditionalNav.getNavigationEndpoint()) + fields(conditionalService.getServiceEndpoint());
    }

    private static void logOrder(String route, List<?> rows, int download, int before, int expected, int actual) {
        if (!Logger.isDebugEnabled()) return;
        Logger.printDebug(() -> "Playback speed menu: " + route + " count=" + rows.size() + " download=" + download
                + " before=" + before + " expected=" + expected + " actual=" + actual);
        for (int index = 0; index < rows.size(); index++) {
            final int position = index;
            Logger.printDebug(() -> "Playback speed menu: " + route + '[' + position + "] "
                    + describeRow(rows.get(position)));
        }
    }

    /** Injection point. Records the item accepted by the renderer and the adapter row it produced. */
    public static void traceRenderedPlaybackSpeedRow(Object rows, Object source, Object bound) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE || !Logger.isDebugEnabled()) return;
        int index = rows instanceof Collection<?> collection ? collection.size() : -1;
        Logger.printDebug(() -> "Playback speed menu: render[" + index + "] " + describeRow(source)
                + " bound=" + rowId(bound) + " list=" + rowId(rows));
    }

    /** Injection point. Records order at the ListView adapter boundary using the rendered row IDs. */
    public static void tracePlaybackSpeedAdapter(ListAdapter adapter) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE || !Logger.isDebugEnabled() || adapter == null) return;
        try {
            for (int index = 0; index < adapter.getCount(); index++) {
                final int position = index;
                Logger.printDebug(() -> "Playback speed menu: adapter[" + position + "] bound="
                        + rowId(adapter.getItem(position)));
            }
        } catch (RuntimeException ex) {
            Logger.printDebug(() -> "Playback speed menu: adapter trace unavailable");
        }
    }

    private static void traceVisibleSpeedRow(Object item, View icon) {
        if (!Logger.isDebugEnabled()) return;
        icon.post(() -> {
            View child = icon;
            for (ViewParent parent = child.getParent(); parent instanceof View view; parent = view.getParent()) {
                if (view instanceof AdapterView<?> adapter) {
                    final int position = adapter.getPositionForView(icon);
                    Logger.printDebug(() -> "Playback speed menu: visible speed=" + position + " source=" + rowId(item));
                    return;
                }
                // Adapter positions in RecyclerView are obfuscated. Log the actual
                // child index and its screen position separately from the model index.
                if (view instanceof ViewGroup group
                        && view.getClass().getName().equals("android.support.v7.widget.RecyclerView")) {
                    final int visibleChild = group.indexOfChild(child);
                    final int[] xy = new int[2];
                    child.getLocationOnScreen(xy);
                    Logger.printDebug(() -> "Playback speed menu: visible recycler child=" + visibleChild
                            + " y=" + xy[1] + " source=" + rowId(item));
                    return;
                }
                child = view;
            }
            Logger.printDebug(() -> "Playback speed menu: speed bound source=" + rowId(item)
                    + " view=" + rowId(icon) + " attached=" + icon.isAttachedToWindow());
        });
    }

    private static boolean isPlaybackSpeedItem(@Nullable Object item) throws InvalidProtocolBufferException {
        return item instanceof MessageLite message && MenuItem.parseFrom(message.toByteArray())
                .getMenuNavigationItemRenderer().getMorphePlaybackSpeed();
    }

    /** Injection point. Supplies the speed icon even if the native menu mapper returned no drawable. */
    public static void applyPlaybackSpeedIcon(Object item, ImageView view) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return;
        try {
            if (isPlaybackSpeedItem(item)) {
                int speedIcon = ResourceUtils.getDrawableIdentifier("morphe_ic_sc_speed");
                if (speedIcon != 0) view.setImageResource(speedIcon);
                traceVisibleSpeedRow(item, view);
            }
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "Could not read the playback speed icon marker", ex);
        }
    }

    /** Injection point. Open after the native overflow begins closing. */
    public static void onMenuItemClick(@Nullable Object item) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return;
        try {
            if (isPlaybackSpeedItem(item)) Utils.runOnMainThread(PlaybackSpeedMenuPatch::openPlaybackSpeed);
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "Could not read the clicked playback speed item", ex);
        }
    }

    /** Injection point. Returns false to keep the stock action when unavailable or disabled. */
    public static boolean openPlaybackSpeed() {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return false;

        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        try {
            PlaybackSpeedSheet.show(activity);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open the playback speed sheet", ex);
            return false;
        }
    }
}
