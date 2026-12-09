const dayCount = 8;
const itemCount = 3;
const stockPerSlot = 5;
const totalStock = dayCount * itemCount * stockPerSlot;
const maxQuota = dayCount * itemCount;

class PlayerInput {
  const PlayerInput(this.id, this.name, this.quota);
  final int id;
  final String name;
  final String quota;

  PlayerInput.fromJson(Map<String, dynamic> json)
    : this(json['id'] as int, json['name'] as String, json['quota'] as String);

  Map<String, Object> toJson() => {'id': id, 'name': name, 'quota': quota};
}

class Draft {
  Draft(List<String> items, List<PlayerInput> players)
    : items = List.unmodifiable(items),
      players = List.unmodifiable(players);

  factory Draft.example() => Draft(
    ['道具A', '道具B', '道具C'],
    [
      for (final (index, quota) in [24, 20, 18, 16, 14, 12, 10, 6].indexed)
        PlayerInput(index + 1, '玩家${index + 1}', '$quota'),
    ],
  );

  factory Draft.fromJson(Map<String, dynamic> json) {
    final items = (json['items'] as List).cast<String>();
    final players = (json['players'] as List)
        .map((row) => PlayerInput.fromJson(row as Map<String, dynamic>))
        .toList();
    if (items.length != itemCount ||
        players.map((player) => player.id).toSet().length != players.length) {
      throw const FormatException('草稿格式无效');
    }
    return Draft(items, players);
  }

  final List<String> items;
  final List<PlayerInput> players;

  int get total =>
      players.fold(0, (sum, row) => sum + (parseQuota(row.quota) ?? 0));

  Map<String, Object> toJson() => {
    'items': items,
    'players': players.map((row) => row.toJson()).toList(),
  };
}

int? parseQuota(String text) {
  final value = text.trim();
  return RegExp(r'^-?[0-9]+$').hasMatch(value) ? int.tryParse(value) : null;
}

String? validateDraft(Draft draft) {
  if (draft.items.length != itemCount ||
      draft.items.any((name) => name.trim().isEmpty)) {
    return '请填写全部 3 种道具名称';
  }
  final names = <String>{};
  final ids = <int>{};
  var positive = 0;
  for (final (index, player) in draft.players.indexed) {
    final name = player.name.trim();
    if (name.isEmpty) return '第 ${index + 1} 位玩家的名称不能为空';
    if (!names.add(name)) return '玩家名称重复：$name';
    if (!ids.add(player.id)) return '玩家标识重复';
    final quota = parseQuota(player.quota);
    if (quota == null || quota < 0 || quota > maxQuota) {
      return '$name 的额度须为 0 至 24 的整数';
    }
    if (quota > 0) positive++;
  }
  if (positive < stockPerSlot) return '至少需要 5 名额度大于 0 的玩家';
  if (draft.total != totalStock) return '额度合计须为 120 份';
  return null;
}

class Allocation {
  Allocation(this.id, this.name, this.quota, List<int> days)
    : days = List.unmodifiable(days);

  Allocation.fromJson(Map<String, dynamic> json)
    : this(
        json['id'] as int,
        json['name'] as String,
        json['quota'] as int,
        (json['days'] as List).cast<int>(),
      );

  final int id;
  final String name;
  final int quota;
  final List<int> days;

  Map<String, Object> toJson() => {
    'id': id,
    'name': name,
    'quota': quota,
    'days': days,
  };
}

class Plan {
  Plan(List<String> items, List<Allocation> players)
    : items = List.unmodifiable(items),
      players = List.unmodifiable(players);

  Plan.fromJson(Map<String, dynamic> json)
    : this(
        (json['items'] as List).cast<String>(),
        (json['players'] as List)
            .map((row) => Allocation.fromJson(row as Map<String, dynamic>))
            .toList(),
      );

  final List<String> items;
  final List<Allocation> players;

  Iterable<String> recipients(int day, int item) => players
      .where((row) => row.days[day] & (1 << item) != 0)
      .map((row) => row.name);

  Map<String, Object> toJson() => {
    'items': items,
    'players': players.map((row) => row.toJson()).toList(),
  };
}

String? validatePlan(Plan plan) {
  if (plan.items.length != itemCount ||
      plan.items.any((name) => name.trim().isEmpty)) {
    return '方案的道具名称无效';
  }
  final counts = List.generate(dayCount, (_) => List.filled(itemCount, 0));
  final ids = <int>{};
  final names = <String>{};
  for (final row in plan.players) {
    final name = row.name.trim();
    if (!ids.add(row.id) ||
        name.isEmpty ||
        !names.add(name) ||
        row.quota < 0 ||
        row.quota > maxQuota ||
        row.days.length != dayCount) {
      return '方案中的玩家资料无效';
    }
    var actual = 0;
    for (final (day, mask) in row.days.indexed) {
      if (mask < 0 || mask >= 1 << itemCount) return '方案包含未知道具';
      for (var type = 0; type < itemCount; type++) {
        if (mask & (1 << type) == 0) continue;
        counts[day][type]++;
        actual++;
      }
    }
    if (actual != row.quota) return '$name 的实际分配与额度不符';
  }
  for (final (day, types) in counts.indexed) {
    if (types.any((count) => count != stockPerSlot)) {
      return '第 ${day + 1} 天有道具未按每类 5 份分配';
    }
  }
  return null;
}

Plan generatePlan(Draft draft) {
  final issue = validateDraft(draft);
  if (issue != null) throw FormatException(issue);

  const spreadDays = [0, 4, 2, 6, 1, 5, 3, 7];
  List<Allocation>? best;
  int? bestScore;
  for (var offset = 0; offset < dayCount; offset++) {
    var slot = offset;
    var score = 0;
    final rows = <Allocation>[];
    for (final player in draft.players) {
      final quota = parseQuota(player.quota)!;
      final days = List.filled(dayCount, 0);
      final dailyCounts = List.filled(dayCount, 0);
      for (var j = 0; j < quota; j++, slot++) {
        final day = spreadDays[slot % dayCount];
        days[day] |= 1 << (slot % itemCount);
        dailyCounts[day]++;
      }
      var received = 0;
      for (final (day, count) in dailyCounts.indexed) {
        received += count;
        final error = received * dayCount - quota * (day + 1);
        score += error * error;
      }
      rows.add(Allocation(player.id, player.name.trim(), quota, days));
    }
    if (bestScore == null || score < bestScore) {
      best = rows;
      bestScore = score;
    }
  }

  final plan = Plan(draft.items.map((item) => item.trim()).toList(), best!);
  final error = validatePlan(plan);
  if (error != null) throw StateError(error);
  return plan;
}
