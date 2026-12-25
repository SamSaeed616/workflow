import 'package:flutter/material.dart';

import '../bridge.dart';

class DashboardScreen extends StatefulWidget {
  const DashboardScreen({super.key, required this.model});

  final BotModel model;

  @override
  State<DashboardScreen> createState() => _DashboardScreenState();
}

class _DashboardScreenState extends State<DashboardScreen>
    with WidgetsBindingObserver {
  static const permissionNames = {
    'accessibility': 'Accessibility service',
    'capture': 'Screen capture',
    'overlay': 'Display over other apps (optional)',
    'notifications': 'Notifications',
  };

  Map<String, bool> permissions = const {};

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) refresh();
  }

  Future<void> refresh() async {
    final map = await widget.model.bridge.call<Map<Object?, Object?>>(
      'permissions',
    );
    if (!mounted || map == null) return;
    setState(() => permissions = Map<String, bool>.from(map));
  }

  Future<void> run(String method, [Object? argument]) async {
    final error = await widget.model.command(method, argument);
    if (error != null && mounted) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text(error)));
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.model,
    builder: (context, _) {
      final status = widget.model.status;
      return ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Center(
            child: Chip(label: Text(status.badge, key: const Key('state'))),
          ),
          const SizedBox(height: 12),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              FilledButton(
                onPressed: () => run('start'),
                child: const Text('Start'),
              ),
              const SizedBox(width: 8),
              OutlinedButton(
                onPressed: status.running ? () => run('pause') : null,
                child: Text(status.paused ? 'Resume' : 'Pause'),
              ),
              const SizedBox(width: 8),
              FilledButton.tonal(
                onPressed: () => run('stop'),
                child: const Text('Stop'),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Wrap(
            alignment: WrapAlignment.center,
            children: [
              for (final entry in const {
                'merges': 'Merges',
                'spawns': 'Spawns',
                'orders': 'Orders',
                'learned': 'Learned items',
                'anomalies': 'Anomalies',
              }.entries)
                Card(
                  child: SizedBox(
                    width: 110,
                    child: Padding(
                      padding: const EdgeInsets.all(12),
                      child: Column(
                        children: [
                          Text(
                            '${status.counters[entry.key] ?? 0}',
                            style: Theme.of(context).textTheme.headlineSmall,
                          ),
                          Text(entry.value, textAlign: TextAlign.center),
                        ],
                      ),
                    ),
                  ),
                ),
            ],
          ),
          const Divider(height: 32),
          Text('Permissions', style: Theme.of(context).textTheme.titleMedium),
          for (final entry in permissionNames.entries)
            ListTile(
              leading: Icon(
                permissions[entry.key] == true
                    ? Icons.check_circle
                    : Icons.error_outline,
              ),
              title: Text(entry.value),
              trailing: permissions[entry.key] == true
                  ? null
                  : TextButton(
                      onPressed: () => entry.key == 'capture'
                          ? run('requestCapture')
                          : run('openSettings', entry.key),
                      child: const Text('Grant'),
                    ),
            ),
        ],
      );
    },
  );
}
