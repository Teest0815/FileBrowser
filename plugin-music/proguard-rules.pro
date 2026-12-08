-dontwarn javax.annotation.**
# the API classes live in the app, not in the plugin
-dontwarn com.teest.filebrowser.pluginapi.**
-keep class com.teest.filebrowser.music.Entry { *; }

-allowaccessmodification
-repackageclasses ''
