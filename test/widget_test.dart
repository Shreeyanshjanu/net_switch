import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:net_switch/main.dart';
import 'package:net_switch/src/store_screen.dart';
import 'package:net_switch/src/network_platform_service.dart';

const _methods = MethodChannel(NetworkPlatformService.methodChannelName);
const _events = MethodChannel(NetworkPlatformService.eventChannelName);

Map<String, Object?> _supportedStatus(
        {String mode = '5g_preferred', List<Map<String, Object?>>? sims}) =>
    {
      'hasTelephony': true,
      'sdkInt': 34,
      'androidRelease': '14',
      'manufacturer': 'motorola',
      'model': 'moto g85 5G',
      'phonePermission': true,
      'privilegeMode': 'USB',
      'switchingSupported': true,
      'currentMode': mode,
      'rawAllowedTypes': mode == '5g_preferred' ? 'GSM|LTE|NR' : 'GSM|LTE',
      'liveNetwork': mode == '5g_preferred' ? '5G (NSA)' : '4G LTE',
      'slotIndex': 0,
      'carrierName': 'Jio',
      'sims': sims ??
          [
            {
              'slotIndex': 0,
              'subId': 1,
              'carrierName': 'Jio',
              'displayName': 'Jio'
            },
          ],
      'capabilities': {
        'lte': 'likely',
        'nr': 'supported',
        'nrSource': 'connected to 5G'
      },
      'tileFourGMode': '4g_preferred',
    };

Map<String, Object?> _unsupportedStatus() => {
      'hasTelephony': true,
      'sdkInt': 34,
      'androidRelease': '14',
      'phonePermission': false,
      'privilegeMode': 'NONE',
      'switchingSupported': false,
      'unsupportedReason':
          'Android blocks normal apps from changing the network mode.',
      'currentMode': 'unknown',
      'liveNetwork': 'Phone permission needed',
      'carrierName': 'No SIM detected',
      'sims': <Object?>[],
      'capabilities': {'lte': 'likely', 'nr': 'unknown', 'nrSource': ''},
    };

class _FakeNative {
  _FakeNative(this.status);

  Map<String, Object?> status;
  Map<String, Object?> Function(String mode)? onSwitch;
  int addTileResult = -1;
  final calls = <MethodCall>[];

  List<String> get methodNames => calls.map((c) => c.method).toList();

  Future<Object?> handle(MethodCall call) async {
    calls.add(call);
    switch (call.method) {
      case 'getStatus':
        return status;
      case 'setNetworkMode':
        final mode = (call.arguments as Map)['mode'] as String;
        final res = onSwitch?.call(mode) ?? {'success': true, 'mode': mode};
        if (res['success'] == true) {
          status = _supportedStatus(
              mode: mode, sims: (status['sims'] as List).cast());
        }
        return res;
      case 'requestAddTile':
        return addTileResult;
      case 'openMobileNetworkSettings':
      case 'requestPhonePermission':
      case 'setSlot':
      case 'setTileFourGMode':
        return true;
    }
    return null;
  }
}

Future<_FakeNative> _pumpApp(WidgetTester tester, Map<String, Object?> status,
    {bool store = false}) async {
  tester.view.physicalSize = const Size(1200, 5000);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);

  final fake = _FakeNative(status);
  final messenger = tester.binding.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_methods, fake.handle);
  messenger.setMockMethodCallHandler(_events, (call) async => null);
  addTearDown(() {
    messenger.setMockMethodCallHandler(_methods, null);
    messenger.setMockMethodCallHandler(_events, null);
  });

  await tester
      .pumpWidget(NetworkSwitcherApp(home: store ? const StoreScreen() : null));
  await tester.pumpAndSettle();
  return fake;
}

void main() {
  testWidgets('Play tile works without phone access or USB setup',
      (tester) async {
    final fake = await _pumpApp(tester, _unsupportedStatus(), store: true);
    expect(find.text('4G/5G Switch Quick Tile'), findsOneWidget);
    expect(find.textContaining('USB'), findsNothing);
    await tester.tap(find.text('Open network settings'));
    await tester.pumpAndSettle();
    expect(fake.methodNames, contains('openMobileNetworkSettings'));
    expect(fake.methodNames, isNot(contains('requestPhonePermission')));
    await tester.tap(find.text('Add tile to Quick Settings'));
    await tester.pumpAndSettle();
    expect(find.text('Add the tile manually'), findsOneWidget);
  });

  testWidgets('Play screen does not offer a tile without cellular hardware',
      (tester) async {
    await _pumpApp(tester, {'hasTelephony': false}, store: true);
    expect(find.text('Mobile network unavailable'), findsOneWidget);
    expect(find.text('Add tile to Quick Settings'), findsNothing);
  });

  testWidgets(
      'Play screen distinguishes connection from preferred mode on compact phones',
      (tester) async {
    await _pumpApp(tester, _supportedStatus(), store: true);
    tester.view.physicalSize = const Size(320, 620);
    await tester.pumpAndSettle();
    expect(find.text('5G (NSA)'), findsOneWidget);
    expect(find.textContaining('Current connection'), findsOneWidget);
    expect(find.text('Prefer 5G'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
      'unsupported device shows reason, disables modes, offers settings',
      (tester) async {
    final fake = await _pumpApp(tester, _unsupportedStatus());

    expect(find.byKey(const Key('unsupportedReason')), findsOneWidget);
    expect(
        find.text('Android blocks normal apps from changing the network mode.'),
        findsOneWidget);
    expect(find.byKey(const Key('mode_4g_preferred')), findsNothing);
    expect(find.text('Grant phone permission'), findsOneWidget);
    expect(find.text('Settings shortcut'), findsOneWidget);

    expect(fake.methodNames, isNot(contains('setNetworkMode')));

    await tester.tap(find.text('Open system network settings'));
    await tester.pumpAndSettle();
    expect(fake.methodNames, contains('openMobileNetworkSettings'));
  });

  testWidgets('supported device shows live state and switches to 4G preferred',
      (tester) async {
    final fake = await _pumpApp(tester, _supportedStatus());

    expect(find.text('5G (NSA)'), findsOneWidget);
    expect(find.text('5G Auto'), findsOneWidget); // chip
    expect(find.text('One-tap switching enabled'), findsOneWidget);
    expect(find.byKey(const Key('unsupportedReason')), findsNothing);

    await tester.tap(find.byKey(const Key('mode_4g_preferred')));
    await tester.pumpAndSettle();

    final call = fake.calls.firstWhere((c) => c.method == 'setNetworkMode');
    expect(call.arguments, {'mode': '4g_preferred'});
    expect(find.text('4G / LTE Preferred'),
        findsOneWidget); // chip updated from read-back
    expect(find.text('4G LTE'), findsOneWidget);
    expect(find.text('Network mode set to 4G / LTE Preferred'), findsOneWidget);
  });

  testWidgets('switch failure from native layer is shown as an error',
      (tester) async {
    final fake = await _pumpApp(tester, _supportedStatus());
    fake.onSwitch = (_) => {
          'success': false,
          'error': 'Telephony rejected the change (modem/carrier refused).'
        };

    await tester.tap(find.byKey(const Key('mode_4g_preferred')));
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('errorBanner')), findsOneWidget);
    expect(find.text('Telephony rejected the change (modem/carrier refused).'),
        findsOneWidget);
    expect(find.text('5G Auto'), findsOneWidget); // unchanged

    await tester.tap(find.descendant(
        of: find.byKey(const Key('errorBanner')),
        matching: find.byIcon(Icons.close)));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('errorBanner')), findsNothing);
  });

  testWidgets('LTE-only asks for confirmation first', (tester) async {
    final fake = await _pumpApp(tester, _supportedStatus());
    await tester.tap(find.text('Advanced options'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('mode_4g_only')));
    await tester.pumpAndSettle();
    expect(find.text('Lock to 4G / LTE only?'), findsOneWidget);
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(fake.methodNames, isNot(contains('setNetworkMode')));

    await tester.tap(find.byKey(const Key('mode_4g_only')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Lock to LTE'));
    await tester.pumpAndSettle();
    expect(
        fake.calls.where((c) => c.method == 'setNetworkMode').single.arguments,
        {'mode': '4g_only'});
    expect(find.text('4G / LTE Only'), findsOneWidget);
  });

  testWidgets('live network events update the label', (tester) async {
    await _pumpApp(tester, _supportedStatus(mode: '4g_preferred'));
    expect(find.text('4G LTE'), findsOneWidget);

    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      NetworkPlatformService.eventChannelName,
      const StandardMethodCodec().encodeSuccessEnvelope('4G LTE+'),
      (_) {},
    );
    await tester.pump();
    expect(find.text('4G LTE+'), findsOneWidget);
  });

  testWidgets('add tile falls back to manual instructions', (tester) async {
    final fake = await _pumpApp(tester, _supportedStatus());
    fake.addTileResult = -1;

    await tester.tap(find.text('Add tile to Quick Settings'));
    await tester.pumpAndSettle();
    expect(find.text('Add the tile manually'), findsOneWidget);
    await tester.tap(find.text('OK'));
    await tester.pumpAndSettle();

    fake.addTileResult = NetworkPlatformService.tileAdded;
    await tester.tap(find.text('Add tile to Quick Settings'));
    await tester.pumpAndSettle();
    expect(find.text('Tile added to Quick Settings.'), findsOneWidget);
  });

  testWidgets('dual SIM shows a slot picker and tile mode selector works',
      (tester) async {
    final fake = await _pumpApp(
      tester,
      _supportedStatus(sims: [
        {
          'slotIndex': 0,
          'subId': 1,
          'carrierName': 'Jio',
          'displayName': 'Jio'
        },
        {
          'slotIndex': 1,
          'subId': 2,
          'carrierName': 'Airtel',
          'displayName': 'Airtel'
        },
      ]),
    );

    expect(find.text('SIM 1 · Jio'), findsOneWidget);
    await tester.tap(find.text('SIM 2 · Airtel'));
    await tester.pumpAndSettle();
    expect(fake.calls.firstWhere((c) => c.method == 'setSlot').arguments,
        {'slot': 1});

    await tester.tap(find.text('Advanced options'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('LTE only'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Lock to LTE'));
    await tester.pumpAndSettle();
    expect(
        fake.calls.firstWhere((c) => c.method == 'setTileFourGMode').arguments,
        {'mode': '4g_only'});
  });
}
