import 'dart:convert';

import 'package:alloter/allocation.dart';
import 'package:alloter/android_bridge.dart';
import 'package:alloter/main.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(
    () => messenger.setMockMethodCallHandler(AndroidBridge.channel, null),
  );

  testWidgets('恢复已保存方案，修改草稿后方案仍维持原快照', (tester) async {
    final plan = generatePlan(Draft.example());
    final changes = <Draft>[];
    messenger.setMockMethodCallHandler(AndroidBridge.channel, (call) async {
      switch (call.method) {
        case 'load':
          return {'plan': jsonEncode(plan.toJson())};
        case 'saveDraft':
          changes.add(
            Draft.fromJson(
              jsonDecode(call.arguments as String) as Map<String, dynamic>,
            ),
          );
          return null;
        case 'canOverlay':
          return false;
      }
      fail('Unexpected method ${call.method}');
    });
    await tester.pumpWidget(const AlloterApp());
    await tester.pumpAndSettle();

    final name = find.widgetWithText(TextFormField, '玩家1');
    await tester.enterText(name, '新玩家名');
    await tester.pumpAndSettle();
    expect(changes.last.players.first.name, '新玩家名');
    FocusManager.instance.primaryFocus?.unfocus();
    await tester.tap(find.text('已保存'));
    await tester.pumpAndSettle();
    expect(find.text('校验通过 · 120 份'), findsOneWidget);
    expect(find.text('玩家1'), findsOneWidget);
    expect(find.text('新玩家名'), findsNothing);

    await tester.tap(find.text('开启游戏浮窗'));
    await tester.pumpAndSettle();
    expect(find.text('允许显示在其他应用上层'), findsOneWidget);
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(find.text('校验通过 · 120 份'), findsOneWidget);
  });

  testWidgets('无效草稿禁用生成并显示具体问题', (tester) async {
    messenger.setMockMethodCallHandler(
      AndroidBridge.channel,
      (call) async => null,
    );
    await tester.pumpWidget(const AlloterApp());
    await tester.pumpAndSettle();
    await tester.enterText(find.widgetWithText(TextFormField, '玩家1'), ' ');
    await tester.pumpAndSettle();
    expect(find.text('第 1 位玩家的名称不能为空'), findsOneWidget);
    final generate = tester.widget<FilledButton>(
      find.widgetWithText(FilledButton, '生成分配方案'),
    );
    expect(generate.onPressed, isNull);
  });
}
