import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:readforge_ai/repository.dart';
import 'package:readforge_ai/ui/readforge_ui.dart';

const volume = LibraryBook(
  id: 'book-01',
  title: 'Wind and Water',
  kind: 'TXT',
  filename: 'wind.txt',
  size: 4051,
  pageCount: 2,
  page: 0,
  sentence: 0,
  favorite: false,
  updatedAt: 100,
);
const twoPages = [
  ReaderPage(
    index: 0,
    title: 'Elements',
    text: 'Wind moves across the coast.',
    label: 'Page 1',
  ),
  ReaderPage(
    index: 1,
    title: 'Navigation',
    text: 'An anchor keeps the vessel steady.',
    label: 'Page 2',
  ),
];

class Store extends ReadingRepository {
  Store({this.books = const []});
  List<LibraryBook> books;
  final saved = <ReaderMark>[];
  int pageSaved = 0;
  String? query;
  @override
  Future<List<LibraryBook>> list() async => books;
  @override
  Future<LibraryBook?> importBook() async {
    books = const [volume];
    return volume;
  }

  @override
  Future<ReaderPage> page(String id, int index) async => twoPages[index];
  @override
  Future<List<ReaderPage>> contents(String id) async => twoPages;
  @override
  Future<List<ReaderPage>> search(String id, String q) async {
    query = q;
    return twoPages
        .where((p) => p.text.toLowerCase().contains(q.toLowerCase()))
        .toList();
  }

  @override
  Future<void> setProgress(String id, int page, int sentence) async {
    pageSaved = page;
  }

  @override
  Future<List<ReaderMark>> marks(String id) async => [...saved];
  @override
  Future<void> addMark(String id, int page, int sentence, String note) async {
    saved.add(
      ReaderMark(
        id: saved.length + 1,
        page: page,
        sentence: sentence,
        note: note,
      ),
    );
  }

  @override
  Future<void> removeMark(String id, int mark) async {
    saved.removeWhere((m) => m.id == mark);
  }

  @override
  Future<List<Map<String, dynamic>>> folders() async => [];
}

class Audio extends NarrationController {
  Audio() : super(listen: false);
  @override
  Future<void> load(
    LibraryBook b, {
    required int page,
    required int sentence,
  }) async {
    id = b.id;
    this.page = page;
    this.sentence = sentence;
    sentenceText = twoPages[page].text;
    notifyListeners();
  }

  @override
  Future<void> play() async {
    playing = true;
    notifyListeners();
  }

  @override
  Future<void> pause() async {
    playing = false;
    notifyListeners();
  }

  @override
  Future<void> seek(int page, int sentence) async {
    this.page = page;
    this.sentence = sentence;
    sentenceText = twoPages[page].text;
    notifyListeners();
  }
}

Widget testApp(Widget home) => MaterialApp(
  home: home,
  builder:
      (context, child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(disableAnimations: true),
        child: child!,
      ),
);

void main() {
  testWidgets(
    'Empty library imports and opens a real repository item; learning action is routed',
    (t) async {
      final store = Store();
      final audio = Audio();
      var opened = 0;
      addTearDown(audio.dispose);
      await t.pumpWidget(
        testApp(
          ReadForgeHome(
            repository: store,
            narration: audio,
            onSettings: () {},
            onStudy: () => opened++,
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(find.text('Start with a real document'), findsOneWidget);
      await t.tap(find.byTooltip('Learning tools'));
      expect(opened, 1);
      await t.tap(find.text('Import document'));
      await t.pumpAndSettle();
      expect(find.text('Page 1 of 2'), findsOneWidget);
      expect(
        find.byWidgetPredicate(
          (w) =>
              w is SelectableText && w.data == 'Wind moves across the coast.',
        ),
        findsOneWidget,
      );
    },
  );

  testWidgets(
    'Document search navigates and saves page, while bookmark and note are persisted',
    (t) async {
      final store = Store(books: const [volume]);
      final audio = Audio();
      addTearDown(audio.dispose);
      await t.pumpWidget(
        testApp(
          ReadForgeReader(repository: store, narration: audio, book: volume),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.byTooltip('Search document'));
      await t.pumpAndSettle();
      await t.enterText(find.byType(TextField), 'anchor');
      await t.tap(find.byTooltip('Find in document'));
      await t.pumpAndSettle();
      expect(store.query, 'anchor');
      await t.tap(find.text('Page 2 • Navigation'));
      await t.pumpAndSettle();
      expect(store.pageSaved, 1);
      expect(find.text('Page 2 of 2'), findsOneWidget);
      await t.tap(find.byTooltip('Add bookmark'));
      await t.pumpAndSettle();
      expect(store.saved.single.page, 1);
      expect(store.saved.single.note, '');
      await t.tap(find.byTooltip('Add note'));
      await t.pumpAndSettle();
      await t.enterText(find.byType(TextFormField), 'Review for the exam.');
      await t.tap(find.text('Save note'));
      await t.pumpAndSettle();
      expect(store.saved.last.note, 'Review for the exam.');
    },
  );

  testWidgets(
    'Reader opens the device narrator at the visible page and can pause in the player',
    (t) async {
      final store = Store(books: const [volume]);
      final audio = Audio();
      addTearDown(audio.dispose);
      await t.pumpWidget(
        testApp(
          ReadForgeReader(
            repository: store,
            narration: audio,
            book: volume,
            initialPage: 1,
          ),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.text('Read aloud'));
      await t.pumpAndSettle();
      expect(audio.id, volume.id);
      expect(audio.page, 1);
      expect(audio.playing, isTrue);
      await t.tap(find.byTooltip('Expand audio player'));
      await t.pumpAndSettle();
      expect(find.text('Page 2 of 2 • Sentence 1'), findsOneWidget);
      await t.tap(find.text('Pause'));
      await t.pumpAndSettle();
      expect(audio.playing, isFalse);
    },
  );
}
