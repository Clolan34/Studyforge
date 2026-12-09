import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:readforge_ai/repository.dart';
import 'package:readforge_ai/study/study_hub.dart';

void main() {
  const study = MethodChannel('readforge/study');
  const library = MethodChannel('readforge/library');
  final now = DateTime.now().millisecondsSinceEpoch;
  late List<Map<String, dynamic>> notes;
  late List<Map<String, dynamic>> cards;
  late List<Map<String, dynamic>> nodes;
  late bool hasTimer;
  late int total;

  setUp(() {
    notes = [];
    cards = [];
    nodes = [
      {'id': 12, 'parentId': null, 'label': 'Photosynthesis'},
    ];
    hasTimer = true;
    total = 0;
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(library, (_) async => []);
    messenger.setMockMethodCallHandler(study, (call) async {
      final a = call.arguments as Map? ?? {};
      switch (call.method) {
        case 'snapshot':
          return {
            'notes': notes,
            'cards': cards,
            'goals': [],
            'maps': [
              {'id': 11, 'title': 'Photosynthesis', 'nodes': nodes.length},
            ],
            'timer':
                hasTimer
                    ? {
                      'startedAt': now - 10_000,
                      'targetSeconds': 1500,
                      'elapsedSeconds': 10,
                      'label': 'Reading',
                    }
                    : null,
            'days': [
              {'day': '2026-12-09', 'seconds': total},
            ],
            'totalSeconds': total,
            'totalSessions': total > 0 ? 1 : 0,
            'recentRuns': [],
          };
        case 'addNote':
          notes.add({'id': 1, 'title': a['title'], 'body': a['body']});
          return 1;
        case 'addCard':
          cards.add({
            'id': 2,
            'front': a['front'],
            'back': a['back'],
            'dueAt': now - 5000,
            'reviews': 0,
          });
          return 2;
        case 'reviewCard':
          cards[0]['dueAt'] = now + 86400000;
          cards[0]['reviews'] = 1;
          return now + 86400000;
        case 'finishTimer':
          hasTimer = false;
          total = 10;
          return {'id': 1, 'seconds': 10};
        case 'nodes':
          return nodes;
        case 'addNode':
          nodes.add({'id': 13, 'parentId': a['parentId'], 'label': a['label']});
          return 13;
        default:
          return null;
      }
    });
  });

  testWidgets('manually saves a note and grades a revealed review card', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(home: StudyHub(repository: ReadingRepository())),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('Note'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextFormField).at(0), 'Plant summary');
    await tester.enterText(
      find.byType(TextFormField).at(1),
      'Light gives leaves energy.',
    );
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(find.text('Plant summary'), findsOneWidget);
    await tester.tap(find.text('Flashcards'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Card'));
    await tester.pumpAndSettle();
    await tester.enterText(
      find.byType(TextFormField).at(0),
      'What absorbs light?',
    );
    await tester.enterText(find.byType(TextFormField).at(1), 'Chlorophyll');
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Reveal answer'));
    await tester.pumpAndSettle();
    expect(find.text('Chlorophyll'), findsOneWidget);
    await tester.tap(find.text('Good'));
    await tester.pumpAndSettle();
    expect(find.text('No card is due right now.'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('records an explicit focus finish and edits a mind map', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(home: StudyHub(repository: ReadingRepository())),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('Focus'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Finish and save'));
    await tester.pumpAndSettle();
    expect(total, 10);
    await tester.tap(find.text('Insights'));
    await tester.pumpAndSettle();
    expect(find.text('Saved focus time'), findsOneWidget);
    expect(find.text('10s'), findsWidgets);
    await tester.tap(find.text('Mind maps'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Photosynthesis'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Add branch'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextFormField), 'Light reactions');
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(nodes.last['parentId'], 12);
    expect(find.text('Light reactions'), findsWidgets);
    await tester.pumpWidget(const SizedBox());
  });
  testWidgets('edition 3 keeps notes and flashcards but omits V4-only tabs', (
    tester,
  ) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: StudyHub(repository: ReadingRepository(), edition: 3),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('Revision'), findsOneWidget);
    expect(find.text('Flashcards'), findsOneWidget);
    expect(find.text('Focus'), findsNothing);
    expect(find.text('Mind maps'), findsNothing);
    expect(find.text('Insights'), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}
