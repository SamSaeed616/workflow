import 'package:flutter/material.dart';

import '../bridge.dart';

class CalibrationScreen extends StatefulWidget {
  const CalibrationScreen({super.key, required this.model});

  final BotModel model;

  @override
  State<CalibrationScreen> createState() => _CalibrationScreenState();
}

class _CalibrationScreenState extends State<CalibrationScreen> {
  Map<String, dynamic>? config;

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    final map = await widget.model.bridge.call<Map<Object?, Object?>>(
      'getConfig',
    );
    if (!mounted || map == null) return;
    setState(() => config = Map<String, dynamic>.from(map));
  }

  void message(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> save(String key) async {
    final keys = const {'left', 'right'}.contains(key)
        ? const ['left', 'right']
        : const {'top', 'bottom'}.contains(key)
        ? const ['top', 'bottom']
        : [key];
    final error = await widget.model.command('setConfig', {
      for (final k in keys) k: config![k],
    });
    if (error != null) {
      message(error);
      await load();
    }
  }

  Widget slider(
    String key,
    String label,
    double min,
    double max, {
    bool integer = false,
  }) {
    final value = (config![key] as num).toDouble().clamp(min, max);
    return ListTile(
      title: Text(
        '$label: ${integer ? value.round() : value.toStringAsFixed(3)}',
      ),
      subtitle: Slider(
        value: value,
        min: min,
        max: max,
        divisions: integer ? (max - min).round() : null,
        onChanged: (v) =>
            setState(() => config![key] = integer ? v.round() : v),
        onChangeEnd: (_) => save(key),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (config == null) return const Center(child: CircularProgressIndicator());
    final anchors = (config!['anchors'] as List?) ?? const [];
    return ListView(
      padding: const EdgeInsets.all(8),
      children: [
        slider('rows', 'Grid rows', 1, 20, integer: true),
        slider('cols', 'Grid columns', 1, 20, integer: true),
        slider('left', 'Board left', 0, 1),
        slider('top', 'Board top', 0, 1),
        slider('right', 'Board right', 0, 1),
        slider('bottom', 'Board bottom', 0, 1),
        slider('dragMs', 'Drag duration (ms)', 260, 380, integer: true),
        slider('emptyContrast', 'Empty-cell contrast limit', 1, 80),
        slider('similarity', 'Match threshold', 0.8, 0.99),
        slider('spawnThreshold', 'Spawn when empty cells exceed', 2, 20,
            integer: true),
        slider('sleepMinutes', 'Energy sleep (minutes)', 5, 240, integer: true),
        slider('catIntervalMinutes', 'Cat round every (minutes)', 5, 240,
            integer: true),
        SwitchListTile(
          title: const Text('Debug overlay'),
          value: config!['debugOverlay'] as bool,
          onChanged: (v) {
            setState(() => config!['debugOverlay'] = v);
            save('debugOverlay');
          },
        ),
        SwitchListTile(
          title: const Text('Notify when energy sleep ends'),
          value: config!['wakeNotification'] as bool,
          onChanged: (v) {
            setState(() => config!['wakeNotification'] = v);
            save('wakeNotification');
          },
        ),
        ListTile(
          title: Text('Saved screen points: ${anchors.length}'),
          subtitle: const Text(
            'Start calibration, switch to the game, then use the floating panel.',
          ),
          trailing: IconButton(
            icon: const Icon(Icons.refresh),
            onPressed: load,
          ),
        ),
        OverflowBar(
          alignment: MainAxisAlignment.center,
          spacing: 8,
          children: [
            FilledButton(
              onPressed: () async {
                final error = await widget.model.command('calibrate');
                if (error != null) message(error);
              },
              child: const Text('Start calibration'),
            ),
            TextButton(
              onPressed: () async {
                await widget.model.command('clearAnchors');
                await load();
              },
              child: const Text('Clear points'),
            ),
          ],
        ),
      ],
    );
  }
}
