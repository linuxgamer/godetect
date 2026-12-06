# JNI: the Rust library looks these classes/methods up by symbol name; R8
# renaming either breaks every native call. The class names matter, not just
# the method names.
-keepclasseswithmembernames class dev.godetect.tf2demo.DemoAnalysis {
    native <methods>;
}
-keepclasseswithmembernames class dev.godetect.tf2demo.PlayerBridge {
    native <methods>;
}

# org.json is accessed normally, but keep its API surface stable against
# aggressive shrinking just in case (it is also provided by the platform).
-dontwarn org.json.**
