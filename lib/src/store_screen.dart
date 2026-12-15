import 'dart:async';

import 'package:flutter/material.dart';

import 'network_platform_service.dart';
import 'network_status.dart';

class StoreScreen extends StatefulWidget {
  const StoreScreen({super.key});

  @override
  State<StoreScreen> createState() => _StoreScreenState();
}

class _StoreScreenState extends State<StoreScreen> with WidgetsBindingObserver {
  final service = NetworkPlatformService();
  NetworkStatus? status;
  StreamSubscription<String>? subscription;
  String? live;
  bool failed = false;
  bool busy = false;
  int generation = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    subscription?.cancel();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) refresh();
    if (state == AppLifecycleState.paused) {
      generation++;
      subscription?.cancel();
      subscription = null;
    }
  }

  Future<void> refresh() async {
    final token = ++generation;
    try {
      final result =
          await service.getStatus().timeout(const Duration(seconds: 5));
      if (!mounted || token != generation) return;
      setState(() {
        status = result;
        live = null;
        failed = false;
      });
      if (result.phonePermission && result.hasTelephony) {
        subscription ??= service.liveNetworkStream().listen((value) {
          if (mounted) setState(() => live = value);
        }, onError: (Object _) {});
      }
    } catch (_) {
      if (mounted && token == generation) setState(() => failed = true);
    }
  }

  void show(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> perform(Future<void> Function() task) async {
    if (busy) return;
    setState(() => busy = true);
    try {
      await task();
    } catch (_) {
      show('Android could not complete that action. Try again from Settings.');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> addTile() async {
    final result = await service.requestAddTile();
    if (!mounted) return;
    switch (result) {
      case NetworkPlatformService.tileAdded:
        show('Tile added. Swipe down twice to find it.');
      case NetworkPlatformService.tileAlreadyAdded:
        show('The tile is already in Quick Settings.');
      case NetworkPlatformService.tileNotAdded:
        show('Tile was not added.');
      default:
        await showDialog<void>(
          context: context,
          builder: (context) => AlertDialog(
            title: const Text('Add the tile manually'),
            content: const Text(
                'Swipe down twice. Tap Edit or the pencil, then drag 4G / 5G into your active tiles.'),
            actions: [
              TextButton(
                  onPressed: () => Navigator.pop(context),
                  child: const Text('OK'))
            ],
          ),
        );
    }
  }

  @override
  Widget build(BuildContext context) {
    final s = status;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final cellular = s?.hasTelephony ?? false;
    final allowed = s?.phonePermission ?? false;
    return Scaffold(
      appBar: AppBar(
        title: const FittedBox(
            fit: BoxFit.scaleDown, child: Text('4G/5G Switch Quick Tile')),
        actions: [
          IconButton(
              tooltip: 'Refresh',
              onPressed: refresh,
              icon: const Icon(Icons.refresh))
        ],
      ),
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 560),
            child: s == null && !failed
                ? const Center(child: CircularProgressIndicator())
                : ListView(padding: const EdgeInsets.all(20), children: [
                    if (failed)
                      const Text(
                          'Could not read mobile status. Tap Refresh to retry.'),
                    Card(
                      color: colors.primaryContainer,
                      child: Padding(
                        padding: const EdgeInsets.all(22),
                        child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Icon(Icons.signal_cellular_alt_rounded,
                                  size: 42, color: colors.onPrimaryContainer),
                              const SizedBox(height: 12),
                              Text(
                                  !cellular
                                      ? 'Mobile network unavailable'
                                      : allowed
                                          ? (live ?? s!.liveNetwork)
                                          : 'Mobile network',
                                  style: theme.textTheme.headlineMedium
                                      ?.copyWith(
                                          color: colors.onPrimaryContainer)),
                              const SizedBox(height: 8),
                              Text(
                                  !cellular
                                      ? 'This device may lack a cellular radio or mobile service.'
                                      : allowed
                                          ? 'Current connection on SIM ${s!.slotIndex + 1}. Your preferred mode can be different.'
                                          : 'Choose 4G or 5G in Android settings. The tile opens that screen.',
                                  style: TextStyle(
                                      color: colors.onPrimaryContainer)),
                            ]),
                      ),
                    ),
                    const SizedBox(height: 16),
                    if (cellular)
                      FilledButton.icon(
                          onPressed: busy ? null : () => perform(addTile),
                          icon: const Icon(Icons.add),
                          label: const Text('Add tile to Quick Settings')),
                    OutlinedButton.icon(
                        onPressed: busy
                            ? null
                            : () => perform(() async {
                                  if (!await service
                                      .openMobileNetworkSettings()) {
                                    show(
                                        'Open Settings manually and look for SIMs or Mobile network.');
                                  }
                                }),
                        icon: const Icon(Icons.settings_outlined),
                        label: const Text('Open network settings')),
                    if (cellular) ...[
                      const SizedBox(height: 20),
                      Text('How to switch', style: theme.textTheme.titleMedium),
                      const SizedBox(height: 8),
                      const Text(
                          'Tap the 4G / 5G tile and select your SIM if prompted. Look for Preferred network type or Network mode, then choose LTE or 5G Auto.'),
                      const SizedBox(height: 8),
                      const Text(
                          'Available options depend on your phone and carrier. Choosing 5G still allows 4G when coverage is limited.'),
                      if (!allowed) ...[
                        const Divider(height: 32),
                        const Text(
                            'Optional phone access shows your live connection and SIM on this device. The tile works without it.'),
                        TextButton(
                            onPressed: busy
                                ? null
                                : () => perform(() async {
                                      final granted = await service
                                          .requestPhonePermission();
                                      if (!granted) {
                                        show(
                                            'Phone access is off. You can enable it in App permissions.');
                                      }
                                      if (mounted) await refresh();
                                    }),
                            child: const Text('Show live connection')),
                      ],
                    ],
                    const ExpansionTile(
                        tilePadding: EdgeInsets.zero,
                        title: Text('Privacy policy'),
                        children: [
                          Text(
                              '4G/5G Switch Quick Tile uses optional Phone access to display your network type and identify the active SIM. This information stays in memory on your device. We do not save it to disk, send it to a server, or share it with others. The app has no accounts, advertising or analytics. Revoke Phone access in Android settings at any time. For questions, use the developer contact on our Google Play listing.')
                        ]),
                  ]),
          ),
        ),
      ),
    );
  }
}
