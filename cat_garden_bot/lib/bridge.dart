import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Thin wrapper over the platform channels to the Kotlin engine.
class BotBridge {
  static const control = MethodChannel('catbot/control');
  static const events = EventChannel('catbot/events');

  Stream<Map<String, dynamic>> stream() => events.receiveBroadcastStream().map(
    (e) => Map<String, dynamic>.from(e as Map),
  );

  Future<T?> call<T>(String method, [Object? argument]) =>
      control.invokeMethod<T>(method, argument);
}

class BotStatus {
  const BotStatus({
    this.state = 'IDLE',
    this.paused = false,
    this.running = false,
    this.counters = const {},
  });

  factory BotStatus.fromMap(Map<dynamic, dynamic> map) => BotStatus(
    state: map['state'] as String? ?? 'IDLE',
    paused: map['paused'] as bool? ?? false,
    running: map['running'] as bool? ?? false,
    counters: Map<String, int>.from(map['counters'] as Map? ?? const {}),
  );

  final String state;
  final bool paused;
  final bool running;
  final Map<String, int> counters;

  String get badge => running && paused ? 'PAUSED' : state;
}

/// App-wide state fed by the event channel.
class BotModel extends ChangeNotifier {
  BotModel(this.bridge);

  static const maxLines = 1000;

  final BotBridge bridge;
  BotStatus status = const BotStatus();
  final List<String> logs = [];
  String? _alert;
  StreamSubscription<Map<String, dynamic>>? _subscription;
  bool _disposed = false;

  Future<void> start() async {
    _subscription = bridge.stream().listen(onEvent);
    final lines = await bridge.call<List<Object?>>('logs');
    if (_disposed || lines == null) return;
    logs.insertAll(0, lines.cast<String>().where((l) => !logs.contains(l)));
    notifyListeners();
  }

  void onEvent(Map<String, dynamic> event) {
    switch (event['type']) {
      case 'status':
        status = BotStatus.fromMap(event);
      case 'log':
        logs.add(event['line'] as String);
        if (logs.length > maxLines) logs.removeAt(0);
      case 'alert':
        _alert = '${event['title']}: ${event['message']}';
    }
    notifyListeners();
  }

  String? takeAlert() {
    final alert = _alert;
    _alert = null;
    return alert;
  }

  /// Runs a command and returns a readable error, or null on success.
  Future<String?> command(String method, [Object? argument]) async {
    try {
      await bridge.call<Object?>(method, argument);
      return null;
    } on PlatformException catch (e) {
      return e.message ?? e.code;
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _subscription?.cancel();
    super.dispose();
  }
}
