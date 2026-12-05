import 'dart:convert';

import 'package:flutter/services.dart';

import 'allocation.dart';

class AndroidBridge {
  const AndroidBridge();
  static const channel = MethodChannel('alloter/android');

  Future<Map<String, String?>> load() async =>
      await channel.invokeMapMethod<String, String?>('load') ?? {};

  Future<void> saveDraft(Draft draft) =>
      channel.invokeMethod<void>('saveDraft', jsonEncode(draft.toJson()));

  Future<void> savePlan(Plan plan) {
    final issue = validatePlan(plan);
    if (issue != null) throw FormatException(issue);
    return channel.invokeMethod<void>('savePlan', jsonEncode(plan.toJson()));
  }

  Future<bool> canOverlay() async =>
      await channel.invokeMethod<bool>('canOverlay') ?? false;

  Future<void> openOverlaySettings() =>
      channel.invokeMethod<void>('openOverlaySettings');

  Future<void> startOverlay() => channel.invokeMethod<void>('startOverlay');
}
