import 'package:flutter_test/flutter_test.dart';
import 'package:net_switch/src/network_status.dart';

void main() {
  group('NetworkMode', () {
    test('fromId maps native ids and falls back to unknown', () {
      expect(NetworkMode.fromId('5g_preferred'), NetworkMode.fiveGPreferred);
      expect(NetworkMode.fromId('4g_preferred'), NetworkMode.fourGPreferred);
      expect(NetworkMode.fromId('4g_only'), NetworkMode.fourGOnly);
      expect(NetworkMode.fromId('legacy_only'), NetworkMode.legacyOnly);
      expect(NetworkMode.fromId('bogus'), NetworkMode.unknown);
      expect(NetworkMode.fromId(null), NetworkMode.unknown);
    });
  });

  group('NetworkStatus.fromMap', () {
    test('empty map gives safe defaults', () {
      final s = NetworkStatus.fromMap(const {});
      expect(s.switchingSupported, isFalse);
      expect(s.currentMode, NetworkMode.unknown);
      expect(s.privilegeLabel, 'None');
      expect(s.sims, isEmpty);
      expect(s.tileFourGMode, NetworkMode.fourGPreferred);
      expect(s.nrSupport, 'unknown');
    });

    test('parses a full native snapshot', () {
      final s = NetworkStatus.fromMap({
        'hasTelephony': true,
        'sdkInt': 34,
        'androidRelease': '14',
        'manufacturer': 'motorola',
        'model': 'moto g85 5G',
        'phonePermission': true,
        'privilegeMode': 'SHIZUKU',
        'switchingSupported': true,
        'shizukuInstalled': true,
        'shizukuRunning': true,
        'shizukuGranted': true,
        'shizukuUid': 2000,
        'currentMode': '5g_preferred',
        'rawAllowedTypes': 'GPRS|EDGE|LTE|NR',
        'allowedMask': 528387,
        'liveNetwork': '5G (NSA)',
        'slotIndex': 1,
        'carrierName': 'Jio',
        'sims': [
          {'slotIndex': 0, 'subId': 1, 'carrierName': 'Airtel', 'displayName': 'A'},
          {'slotIndex': 1, 'subId': 2, 'carrierName': 'Jio', 'displayName': 'J'},
        ],
        'capabilities': {'lte': 'likely', 'nr': 'supported', 'nrSource': 'connected to 5G'},
        'tileFourGMode': '4g_only',
      });
      expect(s.hasTelephony, isTrue);
      expect(s.sdkInt, 34);
      expect(s.requiresAndroid12, isFalse);
      expect(s.privilegeLabel, 'Shizuku (ADB shell)');
      expect(s.currentMode, NetworkMode.fiveGPreferred);
      expect(s.sims, hasLength(2));
      expect(s.sims[1].title, 'SIM 2 · Jio');
      expect(s.nrSupport, 'supported');
      expect(s.lteSupport, 'likely');
      expect(s.tileFourGMode, NetworkMode.fourGOnly);
    });

    test('Shizuku running as root and old Android are labelled', () {
      final s = NetworkStatus.fromMap({'privilegeMode': 'SHIZUKU', 'shizukuUid': 0, 'sdkInt': 30});
      expect(s.privilegeLabel, 'Shizuku (root)');
      expect(s.requiresAndroid12, isTrue);
      expect(NetworkStatus.fromMap({'privilegeMode': 'ROOT'}).privilegeLabel, 'Root (su)');
    });

    test('tileFourGMode only accepts LTE modes', () {
      final s = NetworkStatus.fromMap({'tileFourGMode': '5g_preferred'});
      expect(s.tileFourGMode, NetworkMode.fourGPreferred);
    });
  });

  group('SwitchResult.fromMap', () {
    test('null response is a failure', () {
      final r = SwitchResult.fromMap(null);
      expect(r.success, isFalse);
      expect(r.error, isNotNull);
    });

    test('success and failure', () {
      final ok = SwitchResult.fromMap({'success': true, 'mode': '4g_preferred'});
      expect(ok.success, isTrue);
      expect(ok.mode, NetworkMode.fourGPreferred);
      final bad = SwitchResult.fromMap({'success': false, 'error': 'nope'});
      expect(bad.success, isFalse);
      expect(bad.error, 'nope');
    });
  });
}
