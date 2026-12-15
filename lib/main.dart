import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() => runApp(const NetworkSwitcherApp());

class NetworkSwitcherApp extends StatelessWidget {
  const NetworkSwitcherApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: '5G / 4G Switch',
      theme: ThemeData(
        useMaterial3: true,
        colorSchemeSeed: Colors.indigo,
        brightness: Brightness.dark,
      ),
      home: const HomeScreen(),
    );
  }
}

class NetworkPlatformService {
  static const _methods = MethodChannel('com.example.net_switch/methods');
  static const _events = EventChannel('com.example.net_switch/events');

  Future<Map<String, dynamic>> getStatus() async {
    final res = await _methods.invokeMapMethod<String, dynamic>('getStatus');
    return res ?? {};
  }

  Future<Map<String, dynamic>> setNetworkMode(String mode) async {
    final res = await _methods.invokeMapMethod<String, dynamic>(
      'setNetworkMode',
      {'mode': mode},
    );
    return res ?? {'success': false, 'error': 'No response'};
  }

  Future<bool> requestPhonePermission() async =>
      await _methods.invokeMethod<bool>('requestPhonePermission') ?? false;

  Future<bool> requestShizukuPermission() async =>
      await _methods.invokeMethod<bool>('requestShizukuPermission') ?? false;

  Future<int> requestAddTile() async =>
      await _methods.invokeMethod<int>('requestAddTile') ?? -1;

  Future<void> openMobileNetworkSettings() async =>
      await _methods.invokeMethod('openMobileNetworkSettings');

  Future<bool> openShizukuApp() async =>
      await _methods.invokeMethod<bool>('openShizukuApp') ?? false;

  Stream<String> liveNetworkStream() =>
      _events.receiveBroadcastStream().map((e) => e.toString());
}

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with WidgetsBindingObserver {
  final _service = NetworkPlatformService();
  Map<String, dynamic> _status = {};
  String _liveRadio = 'Detecting...';
  String? _errorMessage;
  bool _loading = true;
  bool _switching = false;
  StreamSubscription<String>? _sub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
    _sub = _service.liveNetworkStream().listen((label) {
      if (mounted) setState(() => _liveRadio = label);
    });
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refresh();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _sub?.cancel();
    super.dispose();
  }

  Future<void> _refresh() async {
    setState(() => _loading = true);
    try {
      final data = await _service.getStatus();
      if (!mounted) return;
      setState(() {
        _status = data;
        _liveRadio = (data['liveNetworkLabel'] as String?) ?? 'Unknown';
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _errorMessage = e.toString();
        _loading = false;
      });
    }
  }

  Future<void> _switchMode(String mode) async {
    setState(() {
      _switching = true;
      _errorMessage = null;
    });
    final res = await _service.setNetworkMode(mode);
    if (res['success'] != true) {
      setState(() {
        _errorMessage = (res['error'] as String?) ?? 'Unable to switch mode.';
      });
    }
    await _refresh();
    if (mounted) setState(() => _switching = false);
  }

  Future<void> _handleAddTile() async {
    final code = await _service.requestAddTile();
    if (!mounted) return;
    if (code == -1) {
      showDialog(
        context: context,
        builder: (_) => AlertDialog(
          title: const Text('Add Quick Settings Tile'),
          content: const Text(
            '1. Swipe down twice from the top of your screen.\n'
            '2. Tap the Edit (pencil) icon.\n'
            '3. Find "Network Mode" and drag it into your active tiles.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('OK'),
            ),
          ],
        ),
      );
    } else if (code == 2) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Tile added to Quick Settings!')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final hasTelephony = _status['hasTelephony'] == true;
    final switchingSupported = _status['switchingSupported'] == true;
    final privilegeMode = (_status['privilegeMode'] as String?) ?? 'NONE';
    final currentMode = (_status['currentTargetMode'] as String?) ?? 'unknown';
    final simInfo = (_status['simInfo'] as Map?) ?? {};
    final shizukuRunning = _status['shizukuRunning'] == true;
    final shizukuGranted = _status['shizukuGranted'] == true;
    final sdkInt = (_status['sdkInt'] as int?) ?? 0;

    return Scaffold(
      appBar: AppBar(
        title: const Text('5G / 4G Switch'),
        actions: [
          IconButton(icon: const Icon(Icons.refresh), onPressed: _refresh),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : RefreshIndicator(
              onRefresh: _refresh,
              child: ListView(
                padding: const EdgeInsets.all(16),
                children: [
                  if (_errorMessage != null)
                    Card(
                      color: Theme.of(context).colorScheme.errorContainer,
                      child: Padding(
                        padding: const EdgeInsets.all(12),
                        child: Text(
                          _errorMessage!,
                          style: TextStyle(
                            color: Theme.of(context).colorScheme.onErrorContainer,
                          ),
                        ),
                      ),
                    ),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Live Connection',
                              style: Theme.of(context).textTheme.labelLarge),
                          const SizedBox(height: 6),
                          Row(
                            mainAxisAlignment: MainAxisAlignment.spaceBetween,
                            children: [
                              Text(_liveRadio,
                                  style: Theme.of(context).textTheme.headlineMedium),
                              Chip(
                                label: Text(
                                  (_status['currentTargetLabel'] as String?) ?? 'Unknown',
                                ),
                              ),
                            ],
                          ),
                          const Divider(height: 24),
                          Text(
                            'Carrier: ${simInfo['carrierName'] ?? 'Unknown'} • '
                            'Slot ${((_status['slotIndex'] as int?) ?? 0) + 1}',
                          ),
                          if ((_status['rawAllowedTypes'] as String?)?.isNotEmpty == true)
                            Padding(
                              padding: const EdgeInsets.only(top: 6),
                              child: Text(
                                'Allowed: ${_status['rawAllowedTypes']}',
                                style: Theme.of(context).textTheme.bodySmall,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Preferred Network Mode',
                              style: Theme.of(context).textTheme.titleMedium),
                          const SizedBox(height: 12),
                          _ModeTile(
                            title: '5G Auto (Recommended)',
                            subtitle: 'Enables 5G NR + 4G LTE + voice fallback',
                            selected: currentMode == '5g_preferred',
                            enabled: switchingSupported && !_switching,
                            onTap: () => _switchMode('5g_preferred'),
                          ),
                          _ModeTile(
                            title: '4G / LTE Preferred',
                            subtitle: 'Disables 5G NR to save battery; keeps 4G/3G/2G',
                            selected: currentMode == '4g_preferred',
                            enabled: switchingSupported && !_switching,
                            onTap: () => _switchMode('4g_preferred'),
                          ),
                          _ModeTile(
                            title: '4G / LTE Only',
                            subtitle: 'Locks to LTE only (requires VoLTE for calls)',
                            selected: currentMode == '4g_only',
                            enabled: switchingSupported && !_switching,
                            onTap: () => _switchMode('4g_only'),
                          ),
                          if (!switchingSupported) ...[
                            const SizedBox(height: 8),
                            Text(
                              sdkInt < 31
                                  ? 'Direct switching requires Android 12+ (API 31).'
                                  : 'Switching requires Shizuku (no root) or Root access.',
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                            const SizedBox(height: 8),
                            OutlinedButton.icon(
                              onPressed: _service.openMobileNetworkSettings,
                              icon: const Icon(Icons.settings),
                              label: const Text('Open System Network Settings'),
                            ),
                          ],
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Compatibility & Privileges',
                              style: Theme.of(context).textTheme.titleMedium),
                          const SizedBox(height: 8),
                          _InfoRow('Telephony Hardware', hasTelephony ? 'Supported' : 'Not Supported'),
                          _InfoRow('Android API Level', '$sdkInt'),
                          _InfoRow('Privilege Backend', privilegeMode),
                          const SizedBox(height: 12),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              if (simInfo['hasPermission'] != true)
                                FilledButton.tonal(
                                  onPressed: () async {
                                    await _service.requestPhonePermission();
                                    _refresh();
                                  },
                                  child: const Text('Grant Phone Permission'),
                                ),
                              if (!shizukuRunning)
                                FilledButton.tonal(
                                  onPressed: () async {
                                    final opened = await _service.openShizukuApp();
                                    if (!opened && context.mounted) {
                                      ScaffoldMessenger.of(context).showSnackBar(
                                        const SnackBar(
                                          content: Text('Install & start Shizuku via Wireless Debugging.'),
                                        ),
                                      );
                                    }
                                  },
                                  child: const Text('Start Shizuku'),
                                ),
                              if (shizukuRunning && !shizukuGranted)
                                FilledButton(
                                  onPressed: () async {
                                    await _service.requestShizukuPermission();
                                    _refresh();
                                  },
                                  child: const Text('Authorize Shizuku'),
                                ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('Quick Settings Tile',
                              style: Theme.of(context).textTheme.titleMedium),
                          const SizedBox(height: 8),
                          const Text(
                            'Add the tile to your notification shade to toggle between 5G Auto and 4G / LTE with a single tap.',
                          ),
                          const SizedBox(height: 12),
                          FilledButton.icon(
                            onPressed: _handleAddTile,
                            icon: const Icon(Icons.add_to_home_screen),
                            label: const Text('Add Tile to Quick Settings'),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
    );
  }
}

class _ModeTile extends StatelessWidget {
  final String title;
  final String subtitle;
  final bool selected;
  final bool enabled;
  final VoidCallback onTap;

  const _ModeTile({
    required this.title,
    required this.subtitle,
    required this.selected,
    required this.enabled,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    return ListTile(
      contentPadding: EdgeInsets.zero,
      enabled: enabled,
      leading: Icon(
        selected ? Icons.radio_button_checked : Icons.radio_button_unchecked,
        color: selected ? Theme.of(context).colorScheme.primary : null,
      ),
      title: Text(title),
      subtitle: Text(subtitle),
      onTap: enabled ? onTap : null,
    );
  }
}

class _InfoRow extends StatelessWidget {
  final String label;
  final String value;
  const _InfoRow(this.label, this.value);

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(label),
          Text(value, style: const TextStyle(fontWeight: FontWeight.w600)),
        ],
      ),
    );
  }
}
