import 'package:cat_garden_bot/bridge.dart';
import 'package:cat_garden_bot/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

class FakeBridge extends BotBridge {
  final calls = <String>[];

  @override
  Stream<Map<String, dynamic>> stream() => Stream.value({
    'type': 'status',
    'state': 'MERGING',
    'running': true,
    'paused': false,
    'counters': <Object?, Object?>{'merges': 7},
  });

  @override
  Future<T?> call<T>(String method, [Object? argument]) async {
    calls.add(method);
    final Object? result = switch (method) {
      'logs' => <Object?>['x [merge] item 1: SUCCESS'],
      'permissions' => <Object?, Object?>{'accessibility': true},
      _ => null,
    };
    return result as T?;
  }
}

void main() {
  test('status and logs are read from events', () {
    final model = BotModel(FakeBridge());
    model.onEvent({'type': 'log', 'line': 'a'});
    model.onEvent({'type': 'alert', 'title': 'Paused', 'message': 'why'});
    model.onEvent({'type': 'status', 'running': true, 'paused': true});
    expect(model.logs, ['a']);
    expect(model.takeAlert(), 'Paused: why');
    expect(model.takeAlert(), isNull);
    expect(model.status.badge, 'PAUSED');
  });

  testWidgets('dashboard shows state and sends stop', (tester) async {
    final bridge = FakeBridge();
    await tester.pumpWidget(CatBotApp(bridge: bridge));
    await tester.pumpAndSettle();
    expect(find.text('MERGING'), findsOneWidget);
    expect(find.text('7'), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, 'Stop'));
    expect(bridge.calls, contains('stop'));
  });
}
