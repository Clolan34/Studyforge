import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:readforge_ai/ai/gemini_client.dart';

void main() {
  test(
    'only accepted source labels are shown even when provider invents others',
    () {
      final out = parseAiOutput(
        jsonEncode({
          'body': 'answer',
          'citations': [2, 99, 2, '3', 3],
        }),
        AiMode.chat,
        {2, 3},
      );
      expect(out.citations, [2, 3]);
    },
  );
  test('exam drops malformed and ambiguous options', () {
    final out = parseAiOutput(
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
    expect(out.questions.length, 1);
    expect(out.questions.single.options[out.questions.single.answer], 'false');
  });
  test('unusable output is not shown as a successful generation', () {
    expect(
      () => parseAiOutput('[]', AiMode.chat, {1}),
      throwsA(isA<AiFailure>()),
    );
    expect(
      () => parseAiOutput('{"body":"Not a quiz"}', AiMode.exam, {1}),
      throwsA(isA<AiFailure>()),
    );
  });
  test('exact excerpt cap, source uniqueness and surrogate safety', () {
    final source = List.generate(6000, (_) => '📖').join();
    final pages = List.generate(
      12,
      (i) => (index: i, text: source, label: 'Page ${i + 1}'),
    );
    final excerpts = makeExcerpts([pages.first, ...pages]);
    expect(
      excerpts.map((x) => x.text.length).reduce((a, b) => a + b),
      lessThanOrEqualTo(maxExcerptChars),
    );
    expect(excerpts.map((x) => x.page).toSet().length, excerpts.length);
    expect(limitUtf16('xy📖z', 3), 'xy');
  });
}
