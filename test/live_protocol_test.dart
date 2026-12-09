import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:readforge_ai/live/live_protocol.dart';

void main() {
  test('only Gemini resource IDs are accepted', () {
    expect(
      normalizedLiveModel('models/gemini-3.1-flash-live-preview'),
      'models/$liveDefaultModel',
    );
    expect(normalizedLiveModel('gemini-3.1/../../token'), isNull);
    expect(normalizedLiveModel('https://example.com/gemini-2'), isNull);
  });
  test(
    'Live config includes mic transcription only when selected; caps shared excerpts',
    () {
      final setup = liveSetup('models/$liveDefaultModel')['setup'] as Map;
      expect(setup.containsKey('inputAudioTranscription'), false);
      expect(setup['outputAudioTranscription'], isNotNull);
      expect(
        liveSetup('models/$liveDefaultModel', microphone: true)['setup'],
        contains('inputAudioTranscription'),
      );
      expect(
        limitLiveExcerpt(List.filled(6100, '🎧').join()).runes.length,
        6000,
      );
    },
  );
  test('PCM level and realtime payload use 16 kHz little endian frames', () {
    expect(livePcmLevel(Uint8List.fromList([0, 0, 0, 0])), 0);
    expect(livePcmLevel(Uint8List.fromList([0, 128])), 1);
    final frame = liveAudioFrame(Uint8List.fromList([0, 128]));
    expect(frame['realtimeInput'], {
      'audio': {'mimeType': 'audio/pcm;rate=16000', 'data': 'AIA='},
    });
    expect(liveTextFrame('Explain'), {
      'realtimeInput': {'text': 'Explain'},
    });
  });
}
