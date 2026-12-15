import 'package:flutter/foundation.dart';
import 'src/store_screen.dart';
import 'package:flutter/material.dart';

import 'src/home_screen.dart';

void main() => runApp(const NetworkSwitcherApp());

class NetworkSwitcherApp extends StatelessWidget {
  const NetworkSwitcherApp({super.key, this.home});

  /// Override for tests.
  final Widget? home;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: '4G/5G Switch Quick Tile',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        useMaterial3: true,
        colorSchemeSeed: Colors.indigo,
        brightness: Brightness.light,
      ),
      darkTheme: ThemeData(
        useMaterial3: true,
        colorSchemeSeed: Colors.indigo,
        brightness: Brightness.dark,
      ),
      home: home ?? (kDebugMode ? const HomeScreen() : const StoreScreen()),
    );
  }
}
