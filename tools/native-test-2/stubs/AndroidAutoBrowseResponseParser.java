package app.morphe.extension.music.patches; public class AndroidAutoBrowseResponseParser {
static native ProtoMessage sectionList(app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseResponse b); static native java.util.List<BrowseItem> libraryItems(app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseResponse b);
static class HomePage{native java.util.List<BrowseItem> items();}
static class BrowseItem{native String title(); native byte[] tapCommandBytes(); native byte[] playCommandBytes(); native String subtitle(); native boolean tapStartsPlayback();}}