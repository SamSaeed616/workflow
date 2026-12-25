import 'package:flutter/material.dart';

import '../bridge.dart';

class SafetyScreen extends StatefulWidget {
  const SafetyScreen({super.key, required this.model});

  final BotModel model;

  @override
  State<SafetyScreen> createState() => _SafetyScreenState();
}

class _SafetyScreenState extends State<SafetyScreen> {
  static const toggles = {
    'allowPopupClose': 'Allow safe popup/ad close',
    'allowCornerClose': 'Allow labeled close/skip in ad corners',
    'pauseOnAnomaly': 'Pause on anomaly',
    'volumeKill': 'Volume-down stops the bot',
  };

  Map<String, dynamic> config = {};
  List<Map<String, dynamic>> items = [];

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    final bridge = widget.model.bridge;
    final c = await bridge.call<Map<Object?, Object?>>('getConfig');
    final l = await bridge.call<List<Object?>>('learned');
    if (!mounted) return;
    setState(() {
      config = Map<String, dynamic>.from(c ?? const {});
      items = [
        for (final item in l ?? const [])
          Map<String, dynamic>.from(item! as Map),
      ];
    });
  }

  Future<void> confirmReset() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Reset learned memory?'),
        content: const Text('All item clusters and the blacklist are erased.'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Reset'),
          ),
        ],
      ),
    );
    if (yes != true) return;
    await widget.model.command('resetLearned');
    await load();
  }

  @override
  Widget build(BuildContext context) => ListView(
    children: [
      for (final entry in toggles.entries)
        SwitchListTile(
          title: Text(entry.value),
          value: config[entry.key] as bool? ?? false,
          onChanged: (v) async {
            setState(() => config[entry.key] = v);
            await widget.model.command('setConfig', {entry.key: v});
          },
        ),
      const Divider(),
      ListTile(
        title: Text('Learned items: ${items.length}'),
        trailing: Wrap(
          children: [
            IconButton(icon: const Icon(Icons.refresh), onPressed: load),
            TextButton(
              onPressed: confirmReset,
              child: const Text('Reset Learned Memory'),
            ),
          ],
        ),
      ),
      for (final item in items)
        ListTile(
          leading: SizedBox.square(
            dimension: 40,
            child: CustomPaint(
              painter: ThumbPainter(List<int>.from(item['thumb'] as List)),
            ),
          ),
          title: Text('Item ${item['id']}'),
          subtitle: Text(
            'Seen ${item['observations']} · merged ${item['merges']}'
            '${item['unmergeable'] == true ? ' · UNMERGEABLE' : ''}',
          ),
          trailing: item['unmergeable'] == true
              ? TextButton(
                  onPressed: () async {
                    await widget.model.command('unblock', item['id']);
                    await load();
                  },
                  child: const Text('Unblock'),
                )
              : null,
        ),
    ],
  );
}

/// Draws the 16x16 grayscale signature so a cluster can be recognised.
class ThumbPainter extends CustomPainter {
  const ThumbPainter(this.gray);

  final List<int> gray;

  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width / 16;
    final h = size.height / 16;
    final paint = Paint();
    for (var i = 0; i < gray.length; i++) {
      paint.color = Color.fromARGB(255, gray[i], gray[i], gray[i]);
      canvas.drawRect(Rect.fromLTWH(i % 16 * w, i ~/ 16 * h, w, h), paint);
    }
  }

  @override
  bool shouldRepaint(ThumbPainter oldDelegate) => oldDelegate.gray != gray;
}
