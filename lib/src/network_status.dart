/// Network modes understood by the native layer (ids match Kotlin `TargetNetworkMode`).
enum NetworkMode {
  fiveGPreferred('5g_preferred', '5G Auto'),
  fourGPreferred('4g_preferred', '4G / LTE Preferred'),
  fourGOnly('4g_only', '4G / LTE Only'),
  legacyOnly('legacy_only', '2G / 3G only'),
  unknown('unknown', 'Unknown');

  const NetworkMode(this.id, this.label);

  final String id;
  final String label;

  static NetworkMode fromId(String? id) => NetworkMode.values
      .firstWhere((m) => m.id == id, orElse: () => NetworkMode.unknown);
}

class SimInfo {
  const SimInfo({
    required this.slotIndex,
    required this.carrierName,
    required this.displayName,
  });

  final int slotIndex;
  final String carrierName;
  final String displayName;

  factory SimInfo.fromMap(Map<dynamic, dynamic> map) => SimInfo(
        slotIndex: (map['slotIndex'] as num?)?.toInt() ?? 0,
        carrierName: (map['carrierName'] as String?) ?? '',
        displayName: (map['displayName'] as String?) ?? '',
      );

  String get title {
    final name = carrierName.isNotEmpty ? carrierName : displayName;
    return 'SIM ${slotIndex + 1}${name.isNotEmpty ? ' · $name' : ''}';
  }
}

/// Immutable snapshot of the native `getStatus` result.
class NetworkStatus {
  const NetworkStatus({
    this.hasTelephony = false,
    this.sdkInt = 0,
    this.androidRelease = '',
    this.manufacturer = '',
    this.model = '',
    this.phonePermission = false,
    this.privilegeMode = 'NONE',
    this.switchingSupported = false,
    this.unsupportedReason,
    this.shizukuInstalled = false,
    this.shizukuRunning = false,
    this.shizukuGranted = false,
    this.shizukuUid = -1,
    this.shizukuLegacy = false,
    this.shizukuPermanentlyDenied = false,
    this.rootAvailable = false,
    this.currentMode = NetworkMode.unknown,
    this.rawAllowedTypes,
    this.readError,
    this.liveNetwork = 'Unknown',
    this.slotIndex = 0,
    this.carrierName = 'Unknown',
    this.sims = const [],
    this.lteSupport = 'unknown',
    this.nrSupport = 'unknown',
    this.nrSource = '',
    this.tileFourGMode = NetworkMode.fourGPreferred,
  });

  final bool hasTelephony;
  final int sdkInt;
  final String androidRelease;
  final String manufacturer;
  final String model;
  final bool phonePermission;
  final String privilegeMode;
  final bool switchingSupported;
  final String? unsupportedReason;
  final bool shizukuInstalled;
  final bool shizukuRunning;
  final bool shizukuGranted;
  final int shizukuUid;
  final bool shizukuLegacy;
  final bool shizukuPermanentlyDenied;
  final bool rootAvailable;
  final NetworkMode currentMode;
  final String? rawAllowedTypes;
  final String? readError;
  final String liveNetwork;
  final int slotIndex;
  final String carrierName;
  final List<SimInfo> sims;
  final String lteSupport;
  final String nrSupport;
  final String nrSource;
  final NetworkMode tileFourGMode;

  bool get requiresAndroid12 => sdkInt > 0 && sdkInt < 31;

  String get privilegeLabel {
    switch (privilegeMode) {
      case 'SHIZUKU':
        return shizukuUid == 0 ? 'Shizuku (root)' : 'Shizuku (ADB shell)';
      case 'ROOT':
        return 'Root (su)';
      default:
        return 'None';
    }
  }

  factory NetworkStatus.fromMap(Map<dynamic, dynamic> map) {
    final caps = (map['capabilities'] as Map?) ?? const {};
    final tileMode = NetworkMode.fromId(map['tileFourGMode'] as String?);
    return NetworkStatus(
      hasTelephony: map['hasTelephony'] == true,
      sdkInt: (map['sdkInt'] as num?)?.toInt() ?? 0,
      androidRelease: (map['androidRelease'] as String?) ?? '',
      manufacturer: (map['manufacturer'] as String?) ?? '',
      model: (map['model'] as String?) ?? '',
      phonePermission: map['phonePermission'] == true,
      privilegeMode: (map['privilegeMode'] as String?) ?? 'NONE',
      switchingSupported: map['switchingSupported'] == true,
      unsupportedReason: map['unsupportedReason'] as String?,
      shizukuInstalled: map['shizukuInstalled'] == true,
      shizukuRunning: map['shizukuRunning'] == true,
      shizukuGranted: map['shizukuGranted'] == true,
      shizukuUid: (map['shizukuUid'] as num?)?.toInt() ?? -1,
      shizukuLegacy: map['shizukuLegacy'] == true,
      shizukuPermanentlyDenied: map['shizukuPermanentlyDenied'] == true,
      rootAvailable: map['rootAvailable'] == true,
      currentMode: NetworkMode.fromId(map['currentMode'] as String?),
      rawAllowedTypes: map['rawAllowedTypes'] as String?,
      readError: map['readError'] as String?,
      liveNetwork: (map['liveNetwork'] as String?) ?? 'Unknown',
      slotIndex: (map['slotIndex'] as num?)?.toInt() ?? 0,
      carrierName: (map['carrierName'] as String?) ?? 'Unknown',
      sims: ((map['sims'] as List?) ?? const [])
          .whereType<Map>()
          .map(SimInfo.fromMap)
          .toList(),
      lteSupport: (caps['lte'] as String?) ?? 'unknown',
      nrSupport: (caps['nr'] as String?) ?? 'unknown',
      nrSource: (caps['nrSource'] as String?) ?? '',
      tileFourGMode: tileMode == NetworkMode.fourGOnly
          ? NetworkMode.fourGOnly
          : NetworkMode.fourGPreferred,
    );
  }
}

/// Result of a switch request.
class SwitchResult {
  const SwitchResult({required this.success, this.mode, this.error});

  final bool success;
  final NetworkMode? mode;
  final String? error;

  factory SwitchResult.fromMap(Map<dynamic, dynamic>? map) {
    if (map == null) {
      return const SwitchResult(success: false, error: 'No response from native layer.');
    }
    return SwitchResult(
      success: map['success'] == true,
      mode: map['mode'] == null ? null : NetworkMode.fromId(map['mode'] as String?),
      error: map['error'] as String?,
    );
  }
}
