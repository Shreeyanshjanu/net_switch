# Shizuku instantiates the UserService by class name via reflection.
-keep class com.example.net_switch.priv.NetworkSwitchUserService { *; }
-keep class com.example.net_switch.INetworkSwitchService { *; }
-keep class com.example.net_switch.INetworkSwitchService$* { *; }
# Shizuku API
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
