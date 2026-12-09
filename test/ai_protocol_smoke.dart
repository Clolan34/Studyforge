import 'dart:convert';
import 'dart:typed_data';
import '../lib/ai/gemini_client.dart';
import '../lib/ai/elevenlabs_client.dart';

Future<void> main() async {
  final citation = parseAiOutput(
    jsonEncode({
      'body': 'answer',
      'citations': [2, 99, 2, '3', 3],
    }),
    AiMode.chat,
    {2, 3},
  );
  assert(citation.citations.join(',') == '2,3');
  final quiz = parseAiOutput(
    jsonEncode({
      'questions': [
        {
          'prompt': 'A',
          'options': ['same', 'same'],
          'answer': 0,
        },
        {
          'prompt': 'B',
          'options': ['true', 'false'],
          'answer': 9,
        },
        {
          'prompt': 'C',
          'options': ['true', 'false'],
          'answer': 1,
          'explanation': 'because',
        },
      ],
    }),
    AiMode.exam,
    {1},
  );
  assert(
    quiz.questions.length == 1 &&
        quiz.questions.single.options[quiz.questions.single.answer] == 'false',
  );
  try {
    parseAiOutput('{"body":"Not a quiz"}', AiMode.exam, {1});
    throw StateError('accepted malformed quiz');
  } on AiFailure {
    /* expected */
  }
  final source = List.generate(6000, (_) => '📖').join();
  final pages = List.generate(
    12,
    (i) => (index: i, label: 'Page $i', text: source),
  );
  final excerpts = makeExcerpts([pages.first, ...pages]);
  assert(
    excerpts.map((p) => p.text.length).reduce((a, b) => a + b) <=
        maxExcerptChars,
  );
  assert(excerpts.map((p) => p.page).toSet().length == excerpts.length);
  assert(limitUtf16('xy📖z', 3) == 'xy');
  final mp3 = Uint8List(128)..setAll(0, [0x49, 0x44, 0x33]);
  assert(looksLikeMp3(mp3) && !looksLikeMp3(Uint8List(128)));
  var called = false;
  try {
    await ElevenLabsClient(
      httpFactory: () {
        called = true;
        throw StateError('unexpected network');
      },
    ).synthesize(
      key: 'fixture',
      clips: [(text: 'Hello', voice: 'https://elsewhere')],
    );
    throw StateError('invalid voice accepted');
  } on AiFailure {
    /* expected */
  }
  assert(!called);
  print(
    'ReadForge: 6 offline AI protocol checks passed; no provider requests made.',
  );
}
