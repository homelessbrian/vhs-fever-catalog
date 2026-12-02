# If a web page ever calls back into the app, keep those methods reachable.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
