import 'dart:async';

import 'package:flutter/material.dart';

import 'network_platform_service.dart';
import 'network_status.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key, this.service});

  /// Injectable for tests.
  final NetworkPlatformService? service;

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with WidgetsBindingObserver {
  late final NetworkPlatformService _service =
      widget.service ?? NetworkPlatformService();

  NetworkStatus _status = const NetworkStatus();
  String? _liveOverride;
  String? _error;
  bool _loading = true;
  bool _switching = false;
  StreamSubscription<String>? _liveSub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
    _liveSub = _service.liveNetworkStream().listen(
      (label) {
        if (mounted) setState(() => _liveOverride = label);
      },
      onError: (Object _) {},
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Re-check after the user returns from Shizuku / Settings / the shade.
    if (state == AppLifecycleState.resumed) _refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _liveSub?.cancel();
    super.dispose();
  }

  Future<void> _refresh() async {
    try {
      final status = await _service.getStatus();
      if (!mounted) return;
      setState(() {
        _status = status;
        _liveOverride = null;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = 'Could not read network status: $e';
        _loading = false;
      });
    }
  }

  Future<void> _switchMode(NetworkMode mode) async {
    if (mode == NetworkMode.fourGOnly && !await _confirmLteOnly()) return;
    setState(() {
      _switching = true;
      _error = null;
    });
    final res = await _service.setNetworkMode(mode);
    if (!mounted) return;
    if (!res.success) {
      setState(() => _error = res.error ?? 'Unable to switch network mode.');
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Network mode set to ${(res.mode ?? mode).label}')),
      );
    }
    await _refresh();
    if (mounted) setState(() => _switching = false);
  }

  Future<bool> _confirmLteOnly() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Lock to 4G / LTE only?'),
        content: const Text(
          'This blocks 2G/3G fallback. Calls and SMS will only work if your '
          'carrier supports VoLTE, and you may lose service where LTE is weak.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Lock to LTE'),
          ),
        ],
      ),
    );
    return ok == true;
  }

  Future<void> _addTile() async {
    final code = await _service.requestAddTile();
    if (!mounted) return;
    switch (code) {
      case NetworkPlatformService.tileAdded:
        _snack('Tile added to Quick Settings.');
      case NetworkPlatformService.tileAlreadyAdded:
        _snack('The tile is already in Quick Settings.');
      case NetworkPlatformService.tileNotAdded:
        _snack('Tile was not added.');
      default:
        _showManualTileSteps();
    }
  }

  void _snack(String msg) =>
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));

  void _showManualTileSteps() {
    showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Add the tile manually'),
        content: const Text(_manualTileSteps),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('OK')),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('4G / 5G Switch'),
        actions: [
          IconButton(
            tooltip: 'Refresh',
            icon: const Icon(Icons.refresh),
            onPressed: _loading ? null : _refresh,
          ),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : RefreshIndicator(
              onRefresh: _refresh,
              child: ListView(
                padding: const EdgeInsets.all(16),
                children: [
                  if (_error != null) _ErrorBanner(
                    message: _error!,
                    onClose: () => setState(() => _error = null),
                  ),
                  _buildStatusCard(context),
                  const SizedBox(height: 12),
                  _buildModeCard(context),
                  const SizedBox(height: 12),
                  _buildCompatibilityCard(context),
                  const SizedBox(height: 12),
                  _buildTileCard(context),
                  const SizedBox(height: 12),
                  _buildGuideCard(context),
                ],
              ),
            ),
    );
  }

  // ------------------------------------------------------------------ cards

  Widget _buildStatusCard(BuildContext context) {
    final theme = Theme.of(context);
    final s = _status;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Live connection', style: theme.textTheme.labelLarge),
            const SizedBox(height: 4),
            Row(
              children: [
                Expanded(
                  child: Text(
                    _liveOverride ?? s.liveNetwork,
                    key: const Key('liveNetwork'),
                    style: theme.textTheme.headlineMedium,
                  ),
                ),
                Chip(
                  key: const Key('currentModeChip'),
                  label: Text(s.currentMode.label),
                ),
              ],
            ),
            const Divider(height: 24),
            Text('Carrier: ${s.carrierName} · SIM ${s.slotIndex + 1}'),
            if (s.rawAllowedTypes != null && s.rawAllowedTypes!.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text(
                  'Allowed (user): ${s.rawAllowedTypes}',
                  style: theme.textTheme.bodySmall,
                ),
              ),
            if (s.readError != null && s.switchingSupported)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text(
                  'Read error: ${s.readError}',
                  style: theme.textTheme.bodySmall
                      ?.copyWith(color: theme.colorScheme.error),
                ),
              ),
            if (s.sims.length > 1) ...[
              const SizedBox(height: 12),
              Wrap(
                spacing: 8,
                children: [
                  for (final sim in s.sims)
                    ChoiceChip(
                      label: Text(sim.title),
                      selected: sim.slotIndex == s.slotIndex,
                      onSelected: _switching
                          ? null
                          : (_) async {
                              await _service.setSlot(sim.slotIndex);
                              await _refresh();
                            },
                    ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildModeCard(BuildContext context) {
    final theme = Theme.of(context);
    final s = _status;
    final enabled = s.switchingSupported && !_switching;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text('Preferred network mode',
                      style: theme.textTheme.titleMedium),
                ),
                if (_switching)
                  const SizedBox(
                    width: 18,
                    height: 18,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  ),
              ],
            ),
            const SizedBox(height: 8),
            _ModeOption(
              key: const Key('mode_5g_preferred'),
              title: '5G Auto (recommended)',
              subtitle: '5G NR + 4G LTE + 3G/2G fallback',
              selected: s.currentMode == NetworkMode.fiveGPreferred,
              enabled: enabled && s.nrSupport != 'unsupported',
              onTap: () => _switchMode(NetworkMode.fiveGPreferred),
            ),
            _ModeOption(
              key: const Key('mode_4g_preferred'),
              title: '4G / LTE preferred',
              subtitle: 'Turns 5G off, keeps 3G/2G fallback for calls',
              selected: s.currentMode == NetworkMode.fourGPreferred,
              enabled: enabled,
              onTap: () => _switchMode(NetworkMode.fourGPreferred),
            ),
            _ModeOption(
              key: const Key('mode_4g_only'),
              title: '4G / LTE only',
              subtitle: 'LTE only, no fallback (needs VoLTE for calls)',
              selected: s.currentMode == NetworkMode.fourGOnly,
              enabled: enabled,
              onTap: () => _switchMode(NetworkMode.fourGOnly),
            ),
            if (!s.switchingSupported) ...[
              const SizedBox(height: 8),
              Container(
                key: const Key('unsupportedReason'),
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: theme.colorScheme.errorContainer,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Text(
                  s.unsupportedReason ?? 'Switching is unavailable on this device.',
                  style: TextStyle(color: theme.colorScheme.onErrorContainer),
                ),
              ),
              const SizedBox(height: 8),
              OutlinedButton.icon(
                onPressed: () async {
                  final ok = await _service.openMobileNetworkSettings();
                  if (!ok && mounted) _snack('Could not open network settings.');
                },
                icon: const Icon(Icons.settings),
                label: const Text('Open system network settings'),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildCompatibilityCard(BuildContext context) {
    final theme = Theme.of(context);
    final s = _status;
    final device = [s.manufacturer, s.model].where((e) => e.isNotEmpty).join(' ');
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Device compatibility', style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            if (device.isNotEmpty) _InfoRow('Device', device),
            _InfoRow('Android', '${s.androidRelease} (API ${s.sdkInt})'),
            _InfoRow('Cellular radio', s.hasTelephony ? 'Present' : 'Not present'),
            _InfoRow('4G / LTE', _supportText(s.lteSupport)),
            _InfoRow('5G NR', _supportText(s.nrSupport)),
            if (s.nrSource.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Text('5G detection: ${s.nrSource}',
                    style: theme.textTheme.bodySmall),
              ),
            _InfoRow('Phone permission', s.phonePermission ? 'Granted' : 'Not granted'),
            _InfoRow('Shizuku', _shizukuText(s)),
            _InfoRow('Privilege backend', s.privilegeLabel),
            _InfoRow('Switching', s.switchingSupported ? 'Available' : 'Unavailable'),
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                if (!s.phonePermission)
                  FilledButton.tonal(
                    onPressed: () async {
                      await _service.requestPhonePermission();
                      await _refresh();
                    },
                    child: const Text('Grant phone permission'),
                  ),
                if (!s.shizukuRunning)
                  FilledButton.tonal(
                    onPressed: () async {
                      final ok = await _service.openShizukuApp();
                      if (!ok && mounted) {
                        _snack('Install Shizuku, then start it with Wireless debugging.');
                      }
                    },
                    child: Text(s.shizukuInstalled ? 'Open Shizuku' : 'Get Shizuku'),
                  ),
                if (s.shizukuRunning && !s.shizukuGranted)
                  FilledButton(
                    onPressed: () async {
                      if (s.shizukuPermanentlyDenied) {
                        _snack('Permission was denied. Allow this app inside the Shizuku app.');
                        await _service.openShizukuApp();
                        return;
                      }
                      try {
                        await _service.requestShizukuPermission();
                      } catch (e) {
                        if (mounted) setState(() => _error = '$e');
                      }
                      await _refresh();
                    },
                    child: const Text('Authorize Shizuku'),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildTileCard(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Quick Settings tile', style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            const Text('Tapping the tile toggles between 5G Auto and:'),
            const SizedBox(height: 8),
            SegmentedButton<NetworkMode>(
              key: const Key('tileModeSelector'),
              segments: const [
                ButtonSegment(
                  value: NetworkMode.fourGPreferred,
                  label: Text('LTE preferred'),
                ),
                ButtonSegment(
                  value: NetworkMode.fourGOnly,
                  label: Text('LTE only'),
                ),
              ],
              selected: {_status.tileFourGMode},
              onSelectionChanged: (sel) async {
                await _service.setTileFourGMode(sel.first);
                await _refresh();
              },
            ),
            const SizedBox(height: 12),
            FilledButton.icon(
              onPressed: _addTile,
              icon: const Icon(Icons.add),
              label: const Text('Add tile to Quick Settings'),
            ),
            const SizedBox(height: 8),
            Text(
              _status.sdkInt >= 33
                  ? 'Android 13+ shows a one-tap "Add tile" prompt.'
                  : _manualTileSteps,
              style: theme.textTheme.bodySmall,
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildGuideCard(BuildContext context) {
    return const Card(
      child: ExpansionTile(
        title: Text('Why Shizuku or root is required'),
        childrenPadding: EdgeInsets.fromLTRB(16, 0, 16, 16),
        expandedCrossAxisAlignment: CrossAxisAlignment.start,
        children: [Text(_setupGuide)],
      ),
    );
  }

  static String _supportText(String v) {
    switch (v) {
      case 'supported':
        return 'Supported';
      case 'likely':
        return 'Likely supported';
      case 'unsupported':
        return 'Not supported';
      default:
        return 'Unknown';
    }
  }

  static String _shizukuText(NetworkStatus s) {
    if (!s.shizukuInstalled && !s.shizukuRunning) return 'Not installed';
    if (!s.shizukuRunning) return 'Installed, not running';
    if (s.shizukuLegacy) return 'Running (update required)';
    if (!s.shizukuGranted) return 'Running, not authorized';
    return 'Authorized';
  }
}

const _manualTileSteps =
    '1. Swipe down twice from the top of the screen.\n'
    '2. Tap the edit (pencil) icon.\n'
    '3. Drag the "4G / 5G" tile into your active tiles.';

const _setupGuide =
    'Android only lets system apps, carrier-privileged apps, the ADB shell and '
    'root change the preferred network type (MODIFY_PHONE_STATE). This app '
    'never fakes a toggle: it runs Android\'s own '
    '"cmd phone set-allowed-network-types-for-users" through Shizuku (which '
    'runs as the ADB shell user) or root, then reads the value back.\n\n'
    'Shizuku setup (no root):\n'
    '1. Install Shizuku from Google Play.\n'
    '2. Settings › About phone › tap Build number 7 times.\n'
    '3. Developer options › enable Wireless debugging (connect to Wi-Fi).\n'
    '4. Open Shizuku › Start via Wireless debugging › Pairing, then enter the code.\n'
    '5. Come back here and tap "Authorize Shizuku".\n\n'
    'Shizuku must be started again after every reboot.\n'
    'Xiaomi/POCO: also enable "USB debugging (Security settings)". '
    'OPPO/OnePlus/Realme: enable "Disable permission monitoring".\n\n'
    'Carrier-locked phones may force their own allowed network types; the '
    'modem uses the intersection of user and carrier settings.';

// ------------------------------------------------------------------ widgets

class _ModeOption extends StatelessWidget {
  const _ModeOption({
    super.key,
    required this.title,
    required this.subtitle,
    required this.selected,
    required this.enabled,
    required this.onTap,
  });

  final String title;
  final String subtitle;
  final bool selected;
  final bool enabled;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final color = Theme.of(context).colorScheme.primary;
    return ListTile(
      contentPadding: EdgeInsets.zero,
      enabled: enabled,
      leading: Icon(
        selected ? Icons.radio_button_checked : Icons.radio_button_unchecked,
        color: selected ? color : null,
      ),
      title: Text(title),
      subtitle: Text(subtitle),
      onTap: enabled && !selected ? onTap : null,
    );
  }
}

class _InfoRow extends StatelessWidget {
  const _InfoRow(this.label, this.value);

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(child: Text(label)),
          const SizedBox(width: 12),
          Flexible(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
          ),
        ],
      ),
    );
  }
}

class _ErrorBanner extends StatelessWidget {
  const _ErrorBanner({required this.message, required this.onClose});

  final String message;
  final VoidCallback onClose;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      key: const Key('errorBanner'),
      color: scheme.errorContainer,
      child: ListTile(
        leading: Icon(Icons.error_outline, color: scheme.onErrorContainer),
        title: Text(message, style: TextStyle(color: scheme.onErrorContainer)),
        trailing: IconButton(
          icon: const Icon(Icons.close),
          color: scheme.onErrorContainer,
          onPressed: onClose,
        ),
      ),
    );
  }
}
