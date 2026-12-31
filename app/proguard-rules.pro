# Keep WebView JS interface methods
-keepclassmembers class com.bgps.player.MainActivity$WebBridge {
    @android.webkit.JavascriptInterface <methods>;
}
