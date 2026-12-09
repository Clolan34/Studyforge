import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

Map<String, dynamic> _map(dynamic raw) =>
    raw is Map ? Map<String, dynamic>.from(raw) : <String, dynamic>{};
int _int(dynamic raw) => raw is num ? raw.toInt() : 0;
String _str(dynamic raw, [String fallback = '']) =>
    raw is String && raw.isNotEmpty ? raw : fallback;

class LibraryBook {
  const LibraryBook({
    required this.id,
    required this.title,
    required this.kind,
    required this.filename,
    required this.size,
    required this.pageCount,
    required this.page,
    required this.sentence,
    required this.updatedAt,
    required this.favorite,
    this.duplicate = false,
    this.folderId,
    this.folderName,
  });

  factory LibraryBook.fromMap(dynamic raw) {
    final p = _map(raw);
    return LibraryBook(
      id: _str(p['id']),
      title: _str(p['title'], 'Untitled document'),
      kind: _str(p['kind']),
      filename: _str(p['filename']),
      size: _int(p['size']),
      pageCount: _int(p['pageCount']),
      page: _int(p['page']),
      sentence: _int(p['sentence']),
      updatedAt: _int(p['updatedAt']),
      favorite: p['favorite'] == true || p['favorite'] == 1,
      duplicate: p['duplicate'] == true,
      folderId: (p['folderId'] as num?)?.toInt(),
      folderName: p['folderName'] as String?,
    );
  }

  final String id, title, kind, filename;
  final int size, pageCount, page, sentence, updatedAt;
  final bool favorite, duplicate;
  final int? folderId;
  final String? folderName;
}

class ReaderPage {
  const ReaderPage({
    required this.index,
    required this.title,
    required this.text,
    required this.label,
  });
  factory ReaderPage.fromMap(dynamic raw) {
    final p = _map(raw);
    return ReaderPage(
      index: _int(p['index']),
      title: _str(p['title']),
      text: _str(p['text'], _str(p['snippet'])),
      label: _str(p['label']),
    );
  }
  final int index;
  final String title, text, label;
}

class ReaderMark {
  const ReaderMark({
    required this.id,
    required this.page,
    required this.sentence,
    required this.note,
  });
  factory ReaderMark.fromMap(dynamic raw) {
    final p = _map(raw);
    return ReaderMark(
      id: _int(p['id']),
      page: _int(p['page']),
      sentence: _int(p['sentence']),
      note: _str(p['note']),
    );
  }
  final int id, page, sentence;
  final String note;
}

class ReadingRepository {
  const ReadingRepository({
    this.channel = const MethodChannel('readforge/library'),
  });
  final MethodChannel channel;
  Future<List<T>> _list<T>(
    String method,
    T Function(dynamic) parse, [
    Map<String, Object?>? args,
  ]) async {
    final raw = await channel.invokeListMethod<dynamic>(method, args) ?? [];
    return raw.map(parse).toList(growable: false);
  }

  Future<List<LibraryBook>> list() => _list('list', LibraryBook.fromMap);
  Future<LibraryBook?> importBook() async {
    final raw = await channel.invokeMethod<dynamic>('importBook');
    return raw == null ? null : LibraryBook.fromMap(raw);
  }

  Future<ReaderPage> page(String id, int index) async => ReaderPage.fromMap(
    await channel.invokeMethod<dynamic>('page', {'id': id, 'index': index}),
  );
  Future<List<ReaderPage>> contents(String id) =>
      _list('contents', ReaderPage.fromMap, {'id': id});
  Future<List<ReaderPage>> search(String id, String query) =>
      _list('search', ReaderPage.fromMap, {'id': id, 'query': query});
  Future<void> setProgress(String id, int page, int sentence) =>
      channel.invokeMethod<void>('setProgress', {
        'id': id,
        'page': page,
        'sentence': sentence,
      });
  Future<void> rename(String id, String title) =>
      channel.invokeMethod<void>('rename', {'id': id, 'title': title});
  Future<void> setFavorite(String id, bool enabled) =>
      channel.invokeMethod<void>('setFavorite', {'id': id, 'enabled': enabled});
  Future<void> delete(String id) =>
      channel.invokeMethod<void>('delete', {'id': id});
  Future<List<ReaderMark>> marks(String id) =>
      _list('marks', ReaderMark.fromMap, {'id': id});
  Future<void> addMark(String id, int page, int sentence, String note) =>
      channel.invokeMethod<void>('addMark', {
        'id': id,
        'page': page,
        'sentence': sentence,
        'note': note,
      });
  Future<void> removeMark(String id, int mark) =>
      channel.invokeMethod<void>('removeMark', {'id': id, 'mark': mark});
  Future<List<Map<String, dynamic>>> folders() => _list('folders', _map);
  Future<int> createFolder(String name) async =>
      _int(await channel.invokeMethod<num>('createFolder', {'name': name}));
  Future<void> moveToFolder(String id, int? folderId) => channel
      .invokeMethod<void>('moveToFolder', {'id': id, 'folderId': folderId});
  Future<void> deleteFolder(int folderId) =>
      channel.invokeMethod<void>('deleteFolder', {'folderId': folderId});
  Future<Map<String, dynamic>> preferences() async =>
      _map(await channel.invokeMethod<dynamic>('preferences'));
  Future<void> savePreferences(
    String theme,
    bool reduceMotion,
    bool onboarded,
  ) => channel.invokeMethod<void>('savePreferences', {
    'theme': theme,
    'reduceMotion': reduceMotion,
    'onboarded': onboarded,
  });
}

class NarrationController extends ChangeNotifier {
  NarrationController({
    this.channel = const MethodChannel('readforge/narration'),
    this.events = const EventChannel('readforge/narrationEvents'),
    bool listen = true,
  }) {
    if (listen) {
      _subscription = events.receiveBroadcastStream().listen(
        _update,
        onError: (Object e) {
          if (!_disposed && e is PlatformException) {
            error = e.message;
            notifyListeners();
          }
        },
      );
      unawaited(_restore());
    }
  }
  final MethodChannel channel;
  final EventChannel events;
  StreamSubscription<dynamic>? _subscription;
  bool _disposed = false;
  String? id, sentenceText, error, voiceId;
  int page = 0, sentence = 0;
  bool playing = false, ready = false;
  double speed = 1, pitch = 1;

  Future<void> _restore() async {
    try {
      _update(await channel.invokeMethod<dynamic>('state'));
    } catch (_) {
      /* No running narrator yet. */
    }
  }

  void _update(dynamic raw) {
    if (_disposed || raw is! Map) return;
    final p = _map(raw);
    if (p.containsKey('id')) id = p['id'] as String?;
    if (p['page'] is num) page = _int(p['page']);
    if (p['sentence'] is num) sentence = _int(p['sentence']);
    if (p['playing'] is bool) playing = p['playing'] as bool;
    if (p['ready'] is bool) ready = p['ready'] as bool;
    if (p['speed'] is num) speed = (p['speed'] as num).toDouble();
    if (p['pitch'] is num) pitch = (p['pitch'] as num).toDouble();
    if (p.containsKey('voiceId')) voiceId = p['voiceId'] as String?;
    if (p.containsKey('sentenceText'))
      sentenceText = p['sentenceText'] as String?;
    if (p.containsKey('error')) error = p['error'] as String?;
    notifyListeners();
  }

  Future<dynamic> _call(String command, [Map<String, Object?>? args]) async {
    if (_disposed) return null;
    try {
      final response = await channel.invokeMethod<dynamic>(command, args);
      _update(response);
      return response;
    } on PlatformException catch (e) {
      if (!_disposed) {
        error = e.message ?? 'Narration is unavailable.';
        notifyListeners();
      }
    } on MissingPluginException {
      if (!_disposed) {
        error = 'Offline narration requires the Android app.';
        notifyListeners();
      }
    }
    return null;
  }

  Future<void> load(
    LibraryBook b, {
    required int page,
    required int sentence,
  }) async {
    await _call('load', {
      'id': b.id,
      'title': b.title,
      'pages': <String>[],
      'totalPages': b.pageCount,
      'startPage': 0,
      'page': page,
      'sentence': sentence,
    });
  }

  Future<void> play() async {
    await _call('play');
  }

  Future<void> pause() async {
    await _call('pause');
  }

  Future<void> stop() async {
    await _call('stop');
  }

  Future<void> next() async {
    await _call('next');
  }

  Future<void> previous() async {
    await _call('previous');
  }

  Future<void> seek(int page, int sentence) async {
    await _call('seek', {'page': page, 'sentence': sentence});
  }

  Future<void> setSpeed(double value) async {
    speed = value.clamp(0.5, 3.0).toDouble();
    if (!_disposed) notifyListeners();
    await _call('setSpeed', {'value': speed});
  }

  Future<void> setPitch(double value) async {
    pitch = value.clamp(0.5, 2.0).toDouble();
    if (!_disposed) notifyListeners();
    await _call('setPitch', {'value': pitch});
  }

  Future<void> setSleep(int minutes) async {
    await _call('setSleep', {'minutes': minutes});
  }

  Future<List<Map<String, dynamic>>> voices() async {
    final result = await _call('voices');
    return result is List ? result.map(_map).toList(growable: false) : [];
  }

  Future<void> setVoice(String id) async {
    voiceId = id;
    await _call('setVoice', {'id': id});
  }

  @override
  void dispose() {
    _disposed = true;
    unawaited(_subscription?.cancel());
    super.dispose();
  }
}
