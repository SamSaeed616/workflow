import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge.dart';

class LogsScreen extends StatefulWidget {
  const LogsScreen({super.key, required this.model});

  final BotModel model;

  @override
  State<LogsScreen> createState() => _LogsScreenState();
}

class _LogsScreenState extends State<LogsScreen> {
  static const filters = [
    'all',
    'state',
    'merge',
    'learn',
    'anomaly',
    'watchdog',
  ];

  String filter = 'all';

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.model,
    builder: (context, _) {
      final lines = widget.model.logs
          .where((l) => filter == 'all' || l.contains('[$filter]'))
          .toList();
      return Column(
        children: [
          Wrap(
            spacing: 6,
            children: [
              for (final f in filters)
                ChoiceChip(
                  label: Text(f),
                  selected: filter == f,
                  onSelected: (_) => setState(() => filter = f),
                ),
            ],
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.end,
            children: [
              TextButton.icon(
                icon: const Icon(Icons.copy),
                label: const Text('Copy / Export Logs'),
                onPressed: () async {
                  await Clipboard.setData(
                    ClipboardData(text: lines.join('\n')),
                  );
                  if (context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      SnackBar(content: Text('Copied ${lines.length} lines')),
                    );
                  }
                },
              ),
              TextButton(
                onPressed: () async {
                  await widget.model.command('clearLogs');
                  setState(widget.model.logs.clear);
                },
                child: const Text('Clear'),
              ),
            ],
          ),
          Expanded(
            child: ListView.builder(
              reverse: true,
              itemCount: lines.length,
              itemBuilder: (context, i) => Padding(
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 1),
                child: Text(
                  lines[lines.length - 1 - i],
                  style: const TextStyle(fontFamily: 'monospace', fontSize: 11),
                ),
              ),
            ),
          ),
        ],
      );
    },
  );
}
