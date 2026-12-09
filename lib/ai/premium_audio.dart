import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'gemini_client.dart';
import 'elevenlabs_client.dart';

const _vault = MethodChannel('readforge/credentials');
const _audio = MethodChannel('readforge/aiAudio');

class PremiumAudioPage extends StatefulWidget {
  const PremiumAudioPage({super.key, required this.output});
  final AiOutput output;
  @override
  State<PremiumAudioPage> createState() => _PremiumAudioPageState();
}

class _PremiumAudioPageState extends State<PremiumAudioPage> {
  final _host = TextEditingController(),
      _tutor = TextEditingController(),
      _key = TextEditingController();
  bool _busy = false, _hasKey = false;
  String? _error;
  bool get _dialogue => widget.output.turns.isNotEmpty;
  List<({String text, String voice})> _clips() {
    if (!_dialogue)
      return [
        (
          text: limitUtf16(widget.output.body, maxPremiumChars),
          voice: _host.text.trim(),
        ),
      ];
    var available = maxPremiumChars;
    final out = <({String text, String voice})>[];
    for (final turn in widget.output.turns) {
      if (available <= 0) break;
      final part = limitUtf16(turn.text, available);
      if (part.isEmpty) break;
      out.add((
        text: part,
        voice: turn.person == 'Tutor' ? _tutor.text.trim() : _host.text.trim(),
      ));
      available -= part.length;
    }
    return out;
  }

  @override
  void initState() {
    super.initState();
    _keyStatus();
  }

  Future<void> _keyStatus() async {
    try {
      final key = await _vault.invokeMethod<String>('get', {
        'provider': 'elevenlabs',
      });
      if (mounted) setState(() => _hasKey = key?.isNotEmpty == true);
    } catch (_) {
      if (mounted)
        setState(() => _error = 'Could not open the local credentials vault.');
    }
  }

  @override
  void dispose() {
    _host.dispose();
    _tutor.dispose();
    _key.dispose();
    super.dispose();
  }

  Future<void> _saveKey(bool remove) async {
    final value = _key.text.trim();
    if (!remove && value.isEmpty) return;
    try {
      await _vault.invokeMethod<void>(remove ? 'clear' : 'set', {
        'provider': 'elevenlabs',
        'value': value,
      });
      _key.clear();
      await _keyStatus();
    } catch (_) {
      if (mounted)
        setState(() => _error = 'Could not update the local ElevenLabs key.');
    }
  }

  Future<void> _create() async {
    final parts = _clips();
    if (parts.isEmpty ||
        parts.any((p) => !validVoiceId.hasMatch(p.voice)) ||
        (_dialogue && parts.map((c) => c.voice).toSet().length < 2)) {
      setState(
        () =>
            _error =
                _dialogue
                    ? 'Enter two different valid ElevenLabs voice IDs.'
                    : 'Enter a valid ElevenLabs voice ID.',
      );
      return;
    }
    final allText = parts.map((p) => p.text).join('\n\n');
    final count = parts.fold<int>(0, (n, p) => n + p.text.length);
    final approved = await showDialog<bool>(
      context: context,
      builder:
          (context) => AlertDialog(
            title: const Text('Send script to ElevenLabs?'),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'ElevenLabs will receive these $count characters and your chosen voice IDs. Your original document is not sent. Provider terms, quotas, and potential charges apply.',
                  ),
                  const SizedBox(height: 12),
                  ExpansionTile(
                    title: const Text('Preview the exact script text'),
                    children: [SelectableText(allText)],
                  ),
                ],
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context, false),
                child: const Text('Keep local'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(context, true),
                child: const Text('Send and generate MP3'),
              ),
            ],
          ),
    );
    if (approved != true || !mounted) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final key = await _vault.invokeMethod<String>('get', {
        'provider': 'elevenlabs',
      });
      final buffer = await ElevenLabsClient().synthesize(
        key: key ?? '',
        clips: parts,
      );
      await _audio.invokeMethod<Object?>('save', {
        'bytes': buffer,
        'title': widget.output.title,
      });
      if (!mounted) return;
      setState(() => _busy = false);
      await Navigator.push(
        context,
        MaterialPageRoute<void>(builder: (_) => const AudioDownloadsPage()),
      );
    } catch (e) {
      if (mounted)
        setState(() {
          _busy = false;
          _error = switch (e) {
            AiFailure() => e.message,
            PlatformException() => e.message ?? 'Could not store the audio.',
            _ => 'Could not generate premium audio.',
          };
        });
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Premium audio')),
    body: ListView(
      padding: const EdgeInsets.all(16),
      children: [
        Text(
          _dialogue ? 'Two-voice podcast' : 'ElevenLabs narration',
          style: Theme.of(context).textTheme.headlineSmall,
        ),
        const Text(
          'This optional online feature uses your own ElevenLabs API key. Generated MP3s are saved on this device and play offline.',
        ),
        const SizedBox(height: 12),
        TextField(
          controller: _key,
          enabled: !_busy,
          obscureText: true,
          autocorrect: false,
          enableSuggestions: false,
          decoration: InputDecoration(
            labelText:
                _hasKey ? 'Replace saved key (optional)' : 'ElevenLabs API key',
          ),
        ),
        Row(
          children: [
            TextButton(
              onPressed: _busy ? null : () => _saveKey(false),
              child: const Text('Save key'),
            ),
            if (_hasKey)
              TextButton(
                onPressed: _busy ? null : () => _saveKey(true),
                child: const Text('Remove key'),
              ),
          ],
        ),
        TextField(
          controller: _host,
          enabled: !_busy,
          autocorrect: false,
          decoration: InputDecoration(
            labelText: _dialogue ? 'Host voice ID' : 'Voice ID',
          ),
        ),
        if (_dialogue) ...[
          const SizedBox(height: 8),
          TextField(
            controller: _tutor,
            enabled: !_busy,
            autocorrect: false,
            decoration: const InputDecoration(labelText: 'Tutor voice ID'),
          ),
        ],
        const SizedBox(height: 10),
        const Text(
          'Use voice IDs you have permission to use. Up to 3,500 characters per render; longer scripts are shortened before review.',
        ),
        const SizedBox(height: 10),
        FilledButton.icon(
          onPressed: _busy || !_hasKey ? null : _create,
          icon: const Icon(Icons.graphic_eq),
          label: Text(_busy ? 'Generating…' : 'Review and generate audio'),
        ),
        if (_busy) const LinearProgressIndicator(),
        if (_error != null)
          Text(
            _error!,
            style: TextStyle(color: Theme.of(context).colorScheme.error),
          ),
      ],
    ),
  );
}

class AudioDownloadsPage extends StatefulWidget {
  const AudioDownloadsPage({super.key});
  @override
  State<AudioDownloadsPage> createState() => _AudioDownloadsPageState();
}

class _AudioDownloadsPageState extends State<AudioDownloadsPage> {
  List<Map<String, dynamic>> _files = [];
  Map<String, dynamic> _status = {};
  bool _loading = true;
  String? _error;
  Timer? _poll;
  bool _polling = false;
  @override
  void initState() {
    super.initState();
    _reload();
    _poll = Timer.periodic(const Duration(milliseconds: 550), (_) => _sync());
  }

  @override
  void dispose() {
    _poll?.cancel();
    unawaited(_audio.invokeMethod<void>('stop').catchError((_) {}));
    super.dispose();
  }

  Future<void> _sync() async {
    if (_polling) return;
    _polling = true;
    try {
      final raw = await _audio.invokeMapMethod<String, dynamic>('state');
      if (mounted && raw != null) setState(() => _status = raw);
    } catch (_) {
      /* Action or list reports errors. */
    } finally {
      _polling = false;
    }
  }

  Future<void> _reload() async {
    try {
      final data =
          (await _audio.invokeListMethod<dynamic>('list') ?? [])
              .whereType<Map>()
              .map((x) => Map<String, dynamic>.from(x))
              .toList();
      if (mounted)
        setState(() {
          _files = data;
          _loading = false;
          _error = null;
        });
    } catch (_) {
      if (mounted)
        setState(() {
          _error = 'Could not open downloaded audio.';
          _loading = false;
        });
    }
  }

  Future<void> _action(String method, String id) async {
    try {
      final raw = await _audio.invokeMethod<dynamic>(method, {'id': id});
      if (!mounted) return;
      if (method == 'delete') {
        await _reload();
      } else if (method == 'export' && raw == true) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('MP3 copied to the location you chose.'),
          ),
        );
      } else if (raw is Map) {
        setState(() => _status = Map<String, dynamic>.from(raw));
      }
    } on PlatformException catch (e) {
      if (mounted)
        setState(() => _error = e.message ?? 'Could not finish audio action.');
    } catch (_) {
      if (mounted) setState(() => _error = 'Could not finish audio action.');
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Audio downloads')),
    body: ListView(
      padding: const EdgeInsets.all(16),
      children: [
        const Text(
          'Locally saved premium MP3s. Playback on this screen works without an internet connection.',
        ),
        if (_loading) const LinearProgressIndicator(),
        if (_error != null || _status['error'] != null)
          Text(
            '${_error ?? _status['error']}',
            style: TextStyle(color: Theme.of(context).colorScheme.error),
          ),
        if (!_loading && _files.isEmpty)
          const Padding(
            padding: EdgeInsets.only(top: 16),
            child: Text('No generated audio is stored yet.'),
          ),
        for (final file in _files)
          Card(
            child: ListTile(
              title: Text(file['title']?.toString() ?? 'Study audio'),
              subtitle: Text(
                _status['id'] == file['id'] && _status['loading'] == true
                    ? 'Opening audio…'
                    : '${((file['size'] as num? ?? 0) / 1024).round()} KB',
              ),
              leading: IconButton(
                onPressed: () {
                  final active =
                      _status['id'] == file['id'] && _status['playing'] == true;
                  _action(active ? 'pause' : 'play', file['id'].toString());
                },
                tooltip: 'Play or pause MP3',
                icon: Icon(
                  _status['id'] == file['id'] && _status['playing'] == true
                      ? Icons.pause
                      : Icons.play_arrow,
                ),
              ),
              trailing: PopupMenuButton<String>(
                itemBuilder:
                    (_) => const [
                      PopupMenuItem(value: 'export', child: Text('Export MP3')),
                      PopupMenuItem(
                        value: 'delete',
                        child: Text('Delete local copy'),
                      ),
                    ],
                onSelected: (value) async {
                  if (value == 'delete') {
                    final confirm = await showDialog<bool>(
                      context: context,
                      builder:
                          (context) => AlertDialog(
                            title: const Text('Delete this local audio?'),
                            actions: [
                              TextButton(
                                onPressed: () => Navigator.pop(context, false),
                                child: const Text('Cancel'),
                              ),
                              FilledButton(
                                onPressed: () => Navigator.pop(context, true),
                                child: const Text('Delete'),
                              ),
                            ],
                          ),
                    );
                    if (confirm != true) return;
                  }
                  await _action(value, file['id'].toString());
                },
              ),
            ),
          ),
      ],
    ),
  );
}
