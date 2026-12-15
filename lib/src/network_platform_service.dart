import 'package:flutter/services.dart';

import 'network_status.dart';

/// Thin wrapper over the platform channels implemented in MainActivity.kt.
class NetworkPlatformService {
  NetworkPlatformService({
    MethodChannel methods = const MethodChannel(methodChannelName),
    EventChannel events = const EventChannel(eventChannelName),
  })  : _methods = methods,
        _events = events;

  static const methodChannelName = 'com.example.net_switch/methods';
  static const eventChannelName = 'com.example.net_switch/events';

  /// Result codes of StatusBarManager.requestAddTileService (Android 13+).
  static const tileManualAddRequired = -1;
  static const tileNotAdded = 0;
  static const tileAlreadyAdded = 1;
  static const tileAdded = 2;

  final MethodChannel _methods;
  final EventChannel _events;

  Future<NetworkStatus> getStatus() async {
    final res = await _methods.invokeMethod<Map<dynamic, dynamic>>('getStatus');
    return NetworkStatus.fromMap(res ?? const {});
  }

  Future<SwitchResult> setNetworkMode(NetworkMode mode) async {
    try {
      final res = await _methods.invokeMethod<Map<dynamic, dynamic>>(
        'setNetworkMode',
        {'mode': mode.id},
      );
      return SwitchResult.fromMap(res);
    } on PlatformException catch (e) {
      return SwitchResult(success: false, error: e.message ?? e.code);
    }
  }

  Future<void> setSlot(int slot) => _methods.invokeMethod('setSlot', {'slot': slot});

  Future<void> setTileFourGMode(NetworkMode mode) =>
      _methods.invokeMethod('setTileFourGMode', {'mode': mode.id});

  Future<bool> requestPhonePermission() async =>
      await _methods.invokeMethod<bool>('requestPhonePermission') ?? false;

  Future<bool> requestShizukuPermission() async =>
      await _methods.invokeMethod<bool>('requestShizukuPermission') ?? false;

  Future<int> requestAddTile() async =>
      await _methods.invokeMethod<int>('requestAddTile') ?? tileManualAddRequired;

  Future<bool> openMobileNetworkSettings() async =>
      await _methods.invokeMethod<bool>('openMobileNetworkSettings') ?? false;

  Future<bool> openShizukuApp() async =>
      await _methods.invokeMethod<bool>('openShizukuApp') ?? false;

  /// Live network label updates (e.g. "5G (NSA)", "4G LTE+").
  Stream<String> liveNetworkStream() =>
      _events.receiveBroadcastStream().map((e) => e.toString());
}
