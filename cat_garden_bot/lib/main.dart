import 'package:flutter/material.dart';

import 'bridge.dart';
import 'screens/calibration_screen.dart';
import 'screens/dashboard_screen.dart';
import 'screens/logs_screen.dart';
import 'screens/safety_screen.dart';

void main() => runApp(const CatBotApp());

class CatBotApp extends StatelessWidget {
  const CatBotApp({super.key, this.bridge});

  final BotBridge? bridge;

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Cat Garden Bot',
    theme: ThemeData(colorSchemeSeed: Colors.teal),
    darkTheme: ThemeData(
      colorSchemeSeed: Colors.teal,
      brightness: Brightness.dark,
    ),
    home: Shell(bridge: bridge ?? BotBridge()),
  );
}

class Shell extends StatefulWidget {
  const Shell({super.key, required this.bridge});

  final BotBridge bridge;

  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  int tab = 0;
  late final BotModel model = BotModel(widget.bridge);

  @override
  void initState() {
    super.initState();
    model.addListener(_showAlert);
    model.start();
  }

  void _showAlert() {
    final alert = model.takeAlert();
    if (alert == null || !mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(alert)));
  }

  @override
  void dispose() {
    model.removeListener(_showAlert);
    model.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Cat Garden Bot')),
    body: switch (tab) {
      0 => DashboardScreen(model: model),
      1 => CalibrationScreen(model: model),
      2 => SafetyScreen(model: model),
      _ => LogsScreen(model: model),
    },
    bottomNavigationBar: NavigationBar(
      selectedIndex: tab,
      onDestinationSelected: (i) => setState(() => tab = i),
      destinations: const [
        NavigationDestination(icon: Icon(Icons.dashboard), label: 'Dashboard'),
        NavigationDestination(icon: Icon(Icons.grid_on), label: 'Calibrate'),
        NavigationDestination(icon: Icon(Icons.shield), label: 'Safety'),
        NavigationDestination(icon: Icon(Icons.article), label: 'Logs'),
      ],
    ),
  );
}
