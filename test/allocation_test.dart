import 'dart:convert';
import 'dart:math';

import 'package:alloter/allocation.dart';
import 'package:flutter_test/flutter_test.dart';

Draft withQuotas(List<int> quotas) => Draft(
  ['矿石', '木材', '结晶'],
  [
    for (final (index, quota) in quotas.indexed)
      PlayerInput(index, 'P$index', '$quota'),
  ],
);

void checkHardRules(Plan plan, List<int> quotas) {
  expect(validatePlan(plan), isNull);
  expect(plan.players.map((row) => row.quota), quotas);
  var total = 0;
  for (var day = 0; day < dayCount; day++) {
    var dayTotal = 0;
    for (var item = 0; item < itemCount; item++) {
      final names = plan.recipients(day, item).toList();
      expect(names, hasLength(stockPerSlot));
      expect(names.toSet(), hasLength(stockPerSlot));
      dayTotal += names.length;
    }
    expect(dayTotal, 15);
    total += dayTotal;
  }
  expect(total, totalStock);
  for (final row in plan.players) {
    final daily = row.days.map(
      (mask) => mask.toRadixString(2).replaceAll('0', '').length,
    );
    final items = List.generate(
      itemCount,
      (item) => row.days.where((mask) => mask & (1 << item) != 0).length,
    );
    expect(daily.reduce(max) - daily.reduce(min), lessThanOrEqualTo(1));
    expect(items.reduce(max) - items.reduce(min), lessThanOrEqualTo(1));
  }
}

void main() {
  test('PRD 示例满足库存、个人额度和均匀性，结果可重复', () {
    final draft = Draft.example();
    final plan = generatePlan(draft);
    checkHardRules(plan, [24, 20, 18, 16, 14, 12, 10, 6]);
    expect(generatePlan(draft).toJson(), plan.toJson());
  });

  test('五名满额玩家每天各领 A/B/C，零额度不影响方案', () {
    final quotas = [24, 24, 0, 24, 24, 24, 0];
    final plan = generatePlan(withQuotas(quotas));
    checkHardRules(plan, quotas);
    for (final row in plan.players) {
      expect(row.days, List.filled(dayCount, row.quota == 0 ? 0 : 7));
    }
  });

  test('120 名各领一份的玩家覆盖每个库存槽位', () {
    final quotas = List.filled(totalStock, 1);
    checkHardRules(generatePlan(withQuotas(quotas)), quotas);
  });

  test('随机合法输入满足分配与均匀性约束', () {
    final random = Random(120);
    for (var run = 0; run < 300; run++) {
      var remaining = totalStock;
      final quotas = <int>[];
      while (remaining > 0) {
        final quota = random.nextInt(min(remaining, maxQuota)) + 1;
        quotas.add(quota);
        remaining -= quota;
      }
      quotas.addAll([0, 0, 0]);
      quotas.shuffle(random);
      checkHardRules(generatePlan(withQuotas(quotas)), quotas);
    }
  });

  final invalidQuotas = [
    [24, 20, 18, 16, 14, 12, 10, 5],
    [24, 20, 18, 16, 14, 12, 10, 7],
    [25, 23, 24, 24, 24],
    [24, 24, 24, 24, 24, -1],
    [24, 24, 24, 24, 0],
  ];
  for (final quotas in invalidQuotas) {
    test('非法额度 $quotas 禁止生成', () {
      final draft = withQuotas(quotas);
      expect(validateDraft(draft), isNotNull);
      expect(() => generatePlan(draft), throwsFormatException);
    });
  }

  test('校验空名、去空格后重名、空道具名、非十进制整数', () {
    final draft = Draft.example();
    final tail = draft.players.skip(1);
    for (final row in [
      const PlayerInput(1, '  ', '24'),
      const PlayerInput(1, ' 玩家2 ', '24'),
      for (final quota in ['24.0', '1e2', '0x18', ''])
        PlayerInput(1, '玩家1', quota),
    ]) {
      expect(validateDraft(Draft(draft.items, [row, ...tail])), isNotNull);
    }
    expect(validateDraft(Draft(['', 'B', 'C'], draft.players)), isNotNull);
  });

  test('独立校验拒绝被破坏或库存不符的结果', () {
    final plan = generatePlan(Draft.example());
    final first = plan.players.first;
    for (final bad in [
      Allocation(first.id, first.name, first.quota, [...first.days]..[0] = 8),
      Allocation(first.id, first.name, first.quota, [...first.days]..[0] = 0),
      Allocation(first.id, first.name, first.quota - 1, first.days),
      Allocation(first.id, first.name, first.quota, first.days.sublist(1)),
    ]) {
      expect(
        validatePlan(Plan(plan.items, [bad, ...plan.players.skip(1)])),
        isNotNull,
      );
    }
    final quotaStillCorrect = List.of(plan.players);
    final second = quotaStillCorrect[1];
    final source = second.days.indexWhere((mask) => mask != 7);
    final mask = second.days[source];
    final alternative = List<int>.generate(7, (index) => index + 1).firstWhere(
      (option) =>
          option != mask &&
          option.toRadixString(2).replaceAll('0', '').length ==
              mask.toRadixString(2).replaceAll('0', '').length,
    );
    quotaStillCorrect[1] = Allocation(
      second.id,
      second.name,
      second.quota,
      [...second.days]..[source] = alternative,
    );
    expect(
      validatePlan(Plan(plan.items, quotaStillCorrect)),
      contains('每类 5 份'),
    );
  });

  test('草稿及有效方案 JSON 往返，全 24 个查询完全一致', () {
    final draft = Draft.example();
    final restored = Draft.fromJson(
      jsonDecode(jsonEncode(draft.toJson())) as Map<String, dynamic>,
    );
    expect(restored.toJson(), draft.toJson());

    final plan = generatePlan(restored);
    final snapshot = Plan.fromJson(
      jsonDecode(jsonEncode(plan.toJson())) as Map<String, dynamic>,
    );
    expect(validatePlan(snapshot), isNull);
    for (var day = 0; day < dayCount; day++) {
      for (var item = 0; item < itemCount; item++) {
        expect(snapshot.recipients(day, item), plan.recipients(day, item));
      }
    }
  });
}
