import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'allocation.dart';
import 'android_bridge.dart';
import 'plan_matrix.dart';

void main() => runApp(const AlloterApp());

class AlloterApp extends StatelessWidget {
  const AlloterApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: '道具分配助手',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xff398bf0),
          brightness: Brightness.dark,
          surface: panelColor,
        ),
        scaffoldBackgroundColor: const Color(0xff0d1523),
        useMaterial3: true,
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xff0d1523),
          surfaceTintColor: Colors.transparent,
          centerTitle: false,
        ),
        inputDecorationTheme: InputDecorationTheme(
          isDense: true,
          filled: true,
          fillColor: panelColor,
          contentPadding: const EdgeInsets.symmetric(
            vertical: 12,
            horizontal: 11,
          ),
          border: OutlineInputBorder(
            borderSide: const BorderSide(color: lineColor),
            borderRadius: BorderRadius.circular(9),
          ),
          enabledBorder: OutlineInputBorder(
            borderSide: const BorderSide(color: lineColor),
            borderRadius: BorderRadius.circular(9),
          ),
        ),
        filledButtonTheme: FilledButtonThemeData(
          style: FilledButton.styleFrom(
            minimumSize: const Size(0, 46),
            backgroundColor: const Color(0xff2878da),
            foregroundColor: Colors.white,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(10),
            ),
            padding: const EdgeInsets.symmetric(horizontal: 12),
          ),
        ),
        outlinedButtonTheme: OutlinedButtonThemeData(
          style: OutlinedButton.styleFrom(
            minimumSize: const Size(0, 46),
            side: const BorderSide(color: lineColor),
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(10),
            ),
            padding: const EdgeInsets.symmetric(horizontal: 12),
          ),
        ),
      ),
      home: const AllocationHome(),
    );
  }
}

class AllocationHome extends StatefulWidget {
  const AllocationHome({super.key});

  @override
  State<AllocationHome> createState() => _AllocationHomeState();
}

class _AllocationHomeState extends State<AllocationHome>
    with WidgetsBindingObserver {
  final _bridge = const AndroidBridge();
  final _configScroll = ScrollController();
  Draft _draft = Draft.example();
  Plan? _saved;
  Plan? _shown;
  int _nextId = 1;
  bool _loading = true;
  bool _working = false;
  bool _waitingPermission = false;
  int _draftRevision = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_restore());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _configScroll.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && _waitingPermission) {
      _waitingPermission = false;
      unawaited(_permissionReturned());
    }
  }

  Future<void> _restore() async {
    final warnings = <String>[];
    try {
      final data = await _bridge.load();
      try {
        final raw = data['draft'];
        if (raw != null) {
          _draft = Draft.fromJson(jsonDecode(raw) as Map<String, dynamic>);
        }
      } catch (_) {
        warnings.add('草稿无法读取，已载入示例');
      }
      try {
        final raw = data['plan'];
        if (raw != null) {
          final plan = Plan.fromJson(jsonDecode(raw) as Map<String, dynamic>);
          if (validatePlan(plan) != null) throw const FormatException();
          _saved = plan;
        }
      } catch (_) {
        warnings.add('已保存的方案无法恢复');
      }
    } catch (_) {
      warnings.add('无法读取本地数据');
    }
    _nextId = _draft.players.fold(
      1,
      (next, row) => row.id >= next ? row.id + 1 : next,
    );
    if (!mounted) return;
    setState(() => _loading = false);
    if (warnings.isNotEmpty) _message(warnings.join('，'));
  }

  void _message(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(text)));
  }

  void _updateDraft(Draft next) {
    setState(() => _draft = next);
    final revision = ++_draftRevision;
    unawaited(_persistDraft(next, revision));
  }

  Future<void> _persistDraft(Draft draft, int revision) async {
    try {
      await _bridge.saveDraft(draft);
    } catch (_) {
      if (revision == _draftRevision) _message('草稿保存失败，请检查设备存储');
    }
  }

  void _editPlayer(PlayerInput replacement) {
    _updateDraft(
      Draft(_draft.items, [
        for (final row in _draft.players)
          if (row.id == replacement.id) replacement else row,
      ]),
    );
  }

  void _addPlayer() {
    _updateDraft(
      Draft(_draft.items, [..._draft.players, PlayerInput(_nextId++, '', '0')]),
    );
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_configScroll.hasClients) {
        unawaited(
          _configScroll.animateTo(
            _configScroll.position.maxScrollExtent,
            duration: const Duration(milliseconds: 240),
            curve: Curves.easeOut,
          ),
        );
      }
    });
  }

  Future<void> _generate() async {
    if (_working) return;
    FocusScope.of(context).unfocus();
    final input = _draft;
    final issue = validateDraft(input);
    if (issue != null) {
      _message(issue);
      return;
    }
    setState(() => _working = true);
    try {
      final plan = await compute(generatePlan, input);
      if (mounted) setState(() => _shown = plan);
    } catch (error) {
      _message('生成失败：$error');
    } finally {
      if (mounted) setState(() => _working = false);
    }
  }

  Future<void> _save(Plan plan) async {
    if (_working) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(_saved == null ? '保存方案？' : '替换已保存方案？'),
        content: const Text('保存后，游戏浮窗将查询这份分配方案。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('确认保存'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _working = true);
    try {
      await _bridge.savePlan(plan);
      if (!mounted) return;
      setState(() => _saved = plan);
      _message('分配方案已保存');
    } catch (_) {
      _message('方案保存失败，请重试');
    } finally {
      if (mounted) setState(() => _working = false);
    }
  }

  Future<void> _openOverlay() async {
    try {
      if (await _bridge.canOverlay()) {
        await _launchOverlay();
        return;
      }
      if (!mounted) return;
      final openSettings = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('允许显示在其他应用上层'),
          content: const Text('在系统设置中为「道具分配助手」开启权限，返回后即可启动浮窗。'),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: const Text('打开设置'),
            ),
          ],
        ),
      );
      if (openSettings == true) {
        _waitingPermission = true;
        await _bridge.openOverlaySettings();
      }
    } catch (_) {
      _waitingPermission = false;
      _message('无法打开悬浮窗，请检查系统授权');
    }
  }

  Future<void> _permissionReturned() async {
    try {
      if (await _bridge.canOverlay()) {
        await _launchOverlay();
      } else {
        _message('未获得悬浮窗权限。仍可查看和保存方案。');
      }
    } catch (_) {
      _message('无法检查悬浮窗权限');
    }
  }

  Future<void> _launchOverlay() async {
    try {
      await _bridge.startOverlay();
      _message('可切换至游戏，点击悬浮球查询');
    } on PlatformException catch (error) {
      _message(error.message ?? '浮窗启动失败，请重试');
    }
  }

  @override
  Widget build(BuildContext context) {
    final plan = _shown;
    return PopScope(
      canPop: plan == null,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && !_working) setState(() => _shown = null);
      },
      child: Scaffold(
        appBar: AppBar(
          title: Text(
            plan == null ? '道具分配助手' : '分配方案',
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
          leading: plan == null
              ? null
              : BackButton(
                  onPressed: _working
                      ? null
                      : () => setState(() => _shown = null),
                ),
          actions: [
            if (plan == null && _saved != null)
              TextButton.icon(
                onPressed: _working
                    ? null
                    : () => setState(() => _shown = _saved),
                icon: const Icon(Icons.folder_open_outlined, size: 19),
                label: const Text('已保存'),
              ),
            if (plan != null)
              IconButton(
                tooltip: '重新生成',
                icon: const Icon(Icons.refresh),
                onPressed: _working ? null : _generate,
              ),
            const SizedBox(width: 8),
          ],
        ),
        body: SafeArea(
          child: _loading
              ? const Center(child: CircularProgressIndicator())
              : plan == null
              ? _config()
              : _result(plan),
        ),
      ),
    );
  }

  Widget _config() {
    final error = validateDraft(_draft);
    final gap = totalStock - _draft.total;
    return Column(
      children: [
        Expanded(
          child: CustomScrollView(
            controller: _configScroll,
            keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
            slivers: [
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(16, 6, 16, 8),
                sliver: SliverList(
                  delegate: SliverChildListDelegate([
                    Text(
                      '新建分配方案',
                      style: Theme.of(context).textTheme.headlineSmall
                          ?.copyWith(fontWeight: FontWeight.w700),
                    ),
                    const SizedBox(height: 12),
                    const Row(
                      children: [
                        Expanded(child: _Metric('分配周期', '8 天')),
                        SizedBox(width: 8),
                        Expanded(child: _Metric('道具类型', '3 种')),
                        SizedBox(width: 8),
                        Expanded(child: _Metric('总库存', '120 份')),
                      ],
                    ),
                    const SizedBox(height: 15),
                    const Text(
                      '道具名称',
                      style: TextStyle(
                        color: muted,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const SizedBox(height: 7),
                    Row(
                      children: [
                        for (final (index, item) in _draft.items.indexed) ...[
                          if (index > 0) const SizedBox(width: 8),
                          Expanded(
                            child: TextFormField(
                              key: ValueKey('item-$index'),
                              initialValue: item,
                              decoration: InputDecoration(
                                labelText: 'ABC'[index],
                                labelStyle: TextStyle(color: itemColors[index]),
                              ),
                              onChanged: (value) {
                                final items = _draft.items.toList()
                                  ..[index] = value;
                                _updateDraft(Draft(items, _draft.players));
                              },
                            ),
                          ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 14),
                    const Divider(color: lineColor, height: 14),
                    const Padding(
                      padding: EdgeInsets.only(top: 5, right: 46),
                      child: Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Text(
                            '玩家名称',
                            style: TextStyle(fontWeight: FontWeight.w600),
                          ),
                          Text(
                            '领取额度',
                            style: TextStyle(fontWeight: FontWeight.w600),
                          ),
                        ],
                      ),
                    ),
                  ]),
                ),
              ),
              SliverPadding(
                padding: const EdgeInsets.symmetric(horizontal: 16),
                sliver: SliverList.builder(
                  itemCount: _draft.players.length,
                  findChildIndexCallback: (key) {
                    final index = _draft.players.indexWhere(
                      (row) => ValueKey(row.id) == key,
                    );
                    return index < 0 ? null : index;
                  },
                  itemBuilder: (context, index) {
                    final row = _draft.players[index];
                    return Padding(
                      key: ValueKey(row.id),
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Row(
                        children: [
                          Expanded(
                            child: TextFormField(
                              initialValue: row.name,
                              decoration: InputDecoration(
                                hintText: '玩家 ${index + 1}',
                              ),
                              onChanged: (name) => _editPlayer(
                                PlayerInput(row.id, name, row.quota),
                              ),
                            ),
                          ),
                          const SizedBox(width: 8),
                          SizedBox(
                            width: 68,
                            child: TextFormField(
                              initialValue: row.quota,
                              textAlign: TextAlign.center,
                              keyboardType:
                                  const TextInputType.numberWithOptions(
                                    signed: true,
                                  ),
                              decoration: const InputDecoration(hintText: '0'),
                              onChanged: (quota) => _editPlayer(
                                PlayerInput(row.id, row.name, quota),
                              ),
                            ),
                          ),
                          IconButton(
                            tooltip: '删除第 ${index + 1} 位玩家',
                            onPressed: () => _updateDraft(
                              Draft(
                                _draft.items,
                                _draft.players
                                    .where((other) => other.id != row.id)
                                    .toList(),
                              ),
                            ),
                            icon: const Icon(Icons.delete_outline, size: 19),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(16, 3, 16, 8),
                sliver: SliverToBoxAdapter(
                  child: OutlinedButton.icon(
                    onPressed: _addPlayer,
                    icon: const Icon(Icons.add),
                    label: const Text('添加玩家'),
                  ),
                ),
              ),
            ],
          ),
        ),
        _Footer(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Row(
                children: [
                  const Text('额度合计'),
                  const Spacer(),
                  Text(
                    '${_draft.total} / $totalStock',
                    style: TextStyle(
                      color: gap == 0 ? success : const Color(0xffffbf65),
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  if (gap != 0)
                    Text(
                      gap > 0 ? '  ·  差 $gap 份' : '  ·  超出 ${-gap} 份',
                      style: const TextStyle(color: muted),
                    ),
                ],
              ),
              if (error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 4),
                  child: Align(
                    alignment: Alignment.centerLeft,
                    child: Text(
                      error,
                      style: TextStyle(
                        color: Theme.of(context).colorScheme.error,
                      ),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ),
              const SizedBox(height: 8),
              SizedBox(
                width: double.infinity,
                child: FilledButton(
                  onPressed: error == null && !_working ? _generate : null,
                  child: Text(_working ? '正在生成…' : '生成分配方案'),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _result(Plan plan) {
    final saved = identical(plan, _saved);
    return Column(
      children: [
        if (_working) const LinearProgressIndicator(),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 3, 16, 9),
          child: Row(
            children: [
              const Icon(Icons.check_circle_outline, size: 18, color: success),
              const SizedBox(width: 7),
              const Expanded(
                child: Text('校验通过 · 120 份', style: TextStyle(color: success)),
              ),
              Text(
                saved ? '已保存' : '待确认保存',
                style: const TextStyle(color: muted),
              ),
            ],
          ),
        ),
        Expanded(
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            child: PlanMatrix(plan),
          ),
        ),
        _Footer(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Row(
                children: [
                  for (final (index, item) in plan.items.indexed)
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.only(right: 7),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            ItemBadge(index, name: item),
                            const SizedBox(width: 5),
                            Flexible(
                              child: Tooltip(
                                message: item,
                                child: Text(
                                  item,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 10),
              SizedBox(
                width: double.infinity,
                child: saved
                    ? FilledButton.icon(
                        onPressed: _working ? null : _openOverlay,
                        icon: const Icon(
                          Icons.picture_in_picture_alt_outlined,
                          size: 19,
                        ),
                        label: const Text('开启游戏浮窗'),
                      )
                    : FilledButton.icon(
                        onPressed: _working ? null : () => _save(plan),
                        icon: const Icon(Icons.save_outlined, size: 19),
                        label: const Text('保存分配方案'),
                      ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _Footer extends StatelessWidget {
  const _Footer({required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.fromLTRB(16, 8, 16, 10),
    child: child,
  );
}

class _Metric extends StatelessWidget {
  const _Metric(this.label, this.value);
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.fromLTRB(11, 9, 8, 8),
    decoration: BoxDecoration(
      color: panelColor,
      border: Border.all(color: lineColor),
      borderRadius: BorderRadius.circular(10),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label, style: const TextStyle(color: muted, fontSize: 12)),
        const SizedBox(height: 3),
        Text(
          value,
          style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
        ),
      ],
    ),
  );
}
