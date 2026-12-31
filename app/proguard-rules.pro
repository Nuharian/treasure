# The page calls into Kotlin through addJavascriptInterface. Those calls
# exist only as strings inside JavaScript, so R8 cannot see them and would
# happily rename or delete every one of them. The bridge is kept by name.
-keep class com.arian.treasure.Bridge { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Named in AndroidManifest.xml.
-keep class com.arian.treasure.MainActivity { *; }
-keep class com.arian.treasure.DownloadReceiver { *; }

# Reflected over by the updater's JSON handling.
-keepclassmembers class org.json.** { *; }
