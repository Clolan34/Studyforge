import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'gemini_client.dart';

final validVoiceId = RegExp(r'^[A-Za-z0-9_-]{8,80}$');
const maxPremiumChars = 3500;

class ElevenLabsClient {
  ElevenLabsClient({HttpClient Function()? httpFactory})
    : _factory = httpFactory ?? HttpClient.new;
  final HttpClient Function() _factory;
  Future<Uint8List> synthesize({
    required String key,
    required List<({String text, String voice})> clips,
  }) async {
    if (key.trim().isEmpty)
      throw const AiFailure('Configure an ElevenLabs API key.');
    if (clips.isEmpty ||
        clips.length > 14 ||
        clips.any(
          (c) => c.text.trim().isEmpty || !validVoiceId.hasMatch(c.voice),
        ) ||
        clips.fold<int>(0, (n, c) => n + c.text.length) > maxPremiumChars) {
      throw const AiFailure('Check voice IDs and the text length.');
    }
    final client = _factory()..connectionTimeout = const Duration(seconds: 18);
    try {
      return await _request(
        client,
        key.trim(),
        clips,
      ).timeout(const Duration(seconds: 70));
    } on IOException {
      throw const AiFailure(
        'Could not contact ElevenLabs. Check your connection.',
      );
    } on TimeoutException {
      throw const AiFailure('ElevenLabs timed out. Try a shorter selection.');
    } finally {
      client.close(force: true);
    }
  }

  Future<Uint8List> _request(
    HttpClient client,
    String key,
    List<({String text, String voice})> clips,
  ) async {
    final dialogue = clips.length > 1;
    final uri = Uri.https(
      'api.elevenlabs.io',
      dialogue
          ? '/v1/text-to-dialogue'
          : '/v1/text-to-speech/${clips.first.voice}',
      {'output_format': 'mp3_44100_128'},
    );
    final req = await client.postUrl(uri);
    req.followRedirects = false;
    req.headers.set('xi-api-key', key);
    req.headers.contentType = ContentType.json;
    req.write(
      jsonEncode(
        dialogue
            ? {
              'inputs':
                  clips
                      .map((c) => {'text': c.text, 'voice_id': c.voice})
                      .toList(),
            }
            : {'text': clips.first.text, 'model_id': 'eleven_multilingual_v2'},
      ),
    );
    final res = await req.close();
    if (res.statusCode != 200)
      throw AiFailure(switch (res.statusCode) {
        400 || 404 || 422 =>
          'ElevenLabs rejected the request. Check the voice IDs and model access.',
        401 ||
        403 => 'ElevenLabs denied access. Check the API key and permissions.',
        402 || 429 => 'ElevenLabs quota or payment limit reached.',
        >= 500 => 'ElevenLabs is temporarily unavailable.',
        _ => 'ElevenLabs did not accept this request.',
      });
    final bytes = BytesBuilder(copy: false);
    await for (final block in res) {
      if (bytes.length + block.length > 12 * 1024 * 1024)
        throw const AiFailure('The returned audio was too large.');
      bytes.add(block);
    }
    final clip = bytes.takeBytes();
    if (!looksLikeMp3(clip))
      throw const AiFailure('ElevenLabs did not return a valid MP3.');
    return clip;
  }
}

bool looksLikeMp3(Uint8List bytes) =>
    bytes.length >= 100 &&
    ((bytes[0] == 0x49 && bytes[1] == 0x44 && bytes[2] == 0x33) ||
        (bytes[0] == 0xff && (bytes[1] & 0xe0) == 0xe0));
