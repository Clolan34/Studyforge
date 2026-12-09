import 'package:flutter/services.dart';

typedef StudyRecord = Map<String, dynamic>;

class StudyBridge {
  const StudyBridge({this.channel = const MethodChannel('readforge/study')});
  final MethodChannel channel;

  Future<StudyRecord> snapshot() async {
    final result = await channel.invokeMapMethod<String, dynamic>('snapshot');
    return result ?? <String, dynamic>{};
  }

  Future<List<StudyRecord>> nodes(int id) async {
    final result = await channel.invokeListMethod<dynamic>('nodes', {'id': id});
    return (result ?? [])
        .whereType<Map>()
        .map((r) => StudyRecord.from(r))
        .toList();
  }

  Future<dynamic> invoke(String action, [Map<String, Object?>? arguments]) =>
      channel.invokeMethod<dynamic>(action, arguments);

  Future<int> addNote({
    required String title,
    required String body,
    String? documentId,
  }) async =>
      ((await invoke('addNote', {
                'title': title,
                'body': body,
                'documentId': documentId,
              }))
              as num)
          .toInt();

  Future<int> addCard({
    required String front,
    required String back,
    String? documentId,
  }) async =>
      ((await invoke('addCard', {
                'front': front,
                'back': back,
                'documentId': documentId,
              }))
              as num)
          .toInt();
}
