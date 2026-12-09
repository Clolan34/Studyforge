import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../repository.dart';
import 'live_protocol.dart';

class LiveLecturer extends StatefulWidget {
  const LiveLecturer({super.key, required this.repository});
  final ReadingRepository repository;

  @override
  State<LiveLecturer> createState() => _LiveLecturerState();
}

class _LiveLecturerState extends State<LiveLecturer>
    with WidgetsBindingObserver {
  static const _vault = MethodChannel('readforge/credentials');
  static const _native = MethodChannel('readforge/liveAudio');
  static const _microphone = EventChannel('readforge/liveMic');
  final _model = TextEditingController(text: liveDefaultModel);
  final _page = TextEditingController(text: '1');
  final _question = TextEditingController();
  final _turns = <({String from, String value})>[];
  String _inputTranscript = '', _outputTranscript = '';
  List<LibraryBook> _books = [];
  LibraryBook? _book;
  late final Future<List<LibraryBook>> _loadBooks;
  WebSocket? _socket;
  HttpClient? _http;
  StreamSubscription<dynamic>? _messages, _mic;
  Timer? _handshake, _sessionLimit, _meterReset;
  int _generation = 0, _pendingOutput = 0;
  bool _connect = false, _connected = false;
  bool _consent = false, _useMic = true, _sharePage = false, _muted = true;
  double _level = 0;
  final List<double> _samples = List.filled(20, 0, growable: true);
  DateTime _meterAt = DateTime.fromMillisecondsSinceEpoch(0);
  String _status = 'Not connected';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _loadBooks = widget.repository.list();
    unawaited(
      _loadBooks.then((value) {
        if (mounted) setState(() => _books = value);
      }, onError: (Object _) {}),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.hidden ||
        state == AppLifecycleState.detached) {
      if (_connected || _connect)
        _end('Session closed when ReadForge left the foreground.');
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _end(null);
    _model.dispose();
    _page.dispose();
    _question.dispose();
    super.dispose();
  }

  void _end(String? message) {
    _generation++;
    _handshake?.cancel();
    _sessionLimit?.cancel();
    _meterReset?.cancel();
    final socket = _socket;
    final messages = _messages;
    final mic = _mic;
    final http = _http;
    _socket = null;
    _http = null;
    _messages = null;
    _mic = null;
    unawaited(messages?.cancel());
    unawaited(mic?.cancel());
    if (socket != null)
      unawaited(
        socket
            .close(WebSocketStatus.normalClosure)
            .then<void>((_) {}, onError: (Object _) {}),
      );
    http?.close(force: true);
    unawaited(_audio('close'));
    if (mounted && message != null) {
      setState(() {
        _storeTurn();
        _connected = false;
        _connect = false;
        _muted = true;
        _level = 0;
        _samples.fillRange(0, _samples.length, 0);
        _consent = false;
        _status = message;
      });
    }
  }

  Future<void> _audio(String method, [Object? args]) async {
    try {
      await _native.invokeMethod<void>(method, args);
    } catch (_) {
      /* Audio controls may already have been released. */
    }
  }

  bool _current(int generation) => mounted && generation == _generation;

  Future<void> _start() async {
    if (!_consent || _connect || _connected) return;
    final model = normalizedLiveModel(_model.text);
    if (model == null) {
      setState(() => _status = 'Enter a valid Gemini Live model ID.');
      return;
    }
    final generation = ++_generation;
    setState(() {
      _connect = true;
      _status = 'Checking your Live settings…';
    });
    final wantsMic = _useMic, sharesExcerpt = _sharePage;
    try {
      final key =
          (await _vault.invokeMethod<String>('get', {
            'provider': 'gemini',
          }))?.trim();
      if (!_current(generation)) return;
      if (key == null || key.isEmpty) {
        _end('Add your Gemini API key in AI settings before starting.');
        return;
      }
      final book = _book;
      String? label, excerpt;
      if (sharesExcerpt) {
        final number = int.tryParse(_page.text.trim());
        if (book == null ||
            number == null ||
            number < 1 ||
            number > book.pageCount) {
          _end('Choose one document and a page number within its range.');
          return;
        }
        final selected = await widget.repository.page(book.id, number - 1);
        if (!_current(generation)) return;
        label = '${book.title} • ${selected.label}';
        excerpt = limitLiveExcerpt(selected.text);
        if (excerpt.isEmpty) {
          _end(
            'That page has no extracted text. Choose a different page or disable sharing.',
          );
          return;
        }
      }
      if (wantsMic) {
        final allowed = await _native.invokeMethod<bool>('permission') ?? false;
        if (!_current(generation)) return;
        if (!allowed) {
          _end(
            'Microphone permission was not granted. Turn off the microphone to use typed questions.',
          );
          return;
        }
        _mic = _microphone.receiveBroadcastStream().listen(
          (data) {
            if (!_current(generation) ||
                !_connected ||
                _muted ||
                data is! Uint8List ||
                data.isEmpty)
              return;
            _send(liveAudioFrame(data));
            _updateMeter(livePcmLevel(data));
          },
          onError: (Object _) {
            if (!_current(generation)) return;
            _muteWithoutEnding();
            setState(
              () =>
                  _status =
                      'Microphone unavailable. You can continue with typed questions.',
            );
          },
        );
      }
      setState(() => _status = 'Connecting securely to Gemini Live…');
      final http =
          HttpClient()..connectionTimeout = const Duration(seconds: 12);
      _http = http;
      final socket = await WebSocket.connect(
        liveWebSocket,
        headers: {'x-goog-api-key': key},
        customClient: http,
      ).timeout(
        const Duration(seconds: 18),
        onTimeout: () {
          http.close(force: true);
          throw TimeoutException('websocket');
        },
      );
      if (!_current(generation)) {
        await socket.close();
        return;
      }
      _socket = socket;
      socket.pingInterval = const Duration(seconds: 20);
      _messages = socket.listen(
        (message) => _receive(message, generation, wantsMic),
        onError: (Object _) {
          if (_current(generation))
            _end(
              'The Live connection failed. Check your network and key, or use document chat.',
            );
        },
        onDone: () {
          if (_current(generation))
            _end(
              'Gemini ended the connection. Check model availability or quota, then reconnect.',
            );
        },
      );
      _handshake = Timer(const Duration(seconds: 12), () {
        if (_current(generation) && !_connected)
          _end(
            'Gemini did not confirm the session. Check the Live model and API key.',
          );
      });
      _send(
        liveSetup(model, label: label, excerpt: excerpt, microphone: wantsMic),
      );
    } catch (_) {
      if (_current(generation)) {
        _end(
          'Could not start Live. Check the API key, model availability and connection. Offline reading is still available.',
        );
      }
    }
  }

  void _send(Map<String, Object?> message) {
    try {
      final socket = _socket;
      if (socket != null && socket.readyState == WebSocket.open) {
        socket.add(jsonEncode(message));
      }
    } catch (_) {
      _end('Gemini Live disconnected.');
    }
  }

  void _receive(dynamic message, int generation, bool wantsMic) {
    if (!_current(generation)) return;
    try {
      if ((message is List && message.length > 1100000) ||
          (message is String && message.length > 1100000))
        return;
      final text =
          message is String ? message : utf8.decode(message as List<int>);
      final raw = jsonDecode(text);
      if (raw is! Map) return;
      if (raw['error'] != null) {
        _end(
          'Gemini rejected the Live request. Check the key, model access and quota.',
        );
        return;
      }
      if (raw['setupComplete'] != null && !_connected) {
        _handshake?.cancel();
        _sessionLimit = Timer(const Duration(minutes: 10), () {
          if (_current(generation))
            _end(
              'Your 10-minute session ended. Start a new session to continue.',
            );
        });
        setState(() {
          _connect = false;
          _connected = true;
          _muted = !wantsMic;
          _turns.clear();
          _inputTranscript = _outputTranscript = '';
          _status =
              wantsMic
                  ? 'Connected • Microphone on'
                  : 'Connected • Typed questions';
        });
        if (wantsMic) unawaited(_enableMic(generation));
      }
      if (!_connected) return;
      final c = raw['serverContent'];
      if (c is Map) {
        if (c['interrupted'] == true) {
          unawaited(_audio('interrupt'));
          setState(_storeTurn);
        }
        final input = c['inputTranscription'];
        final output = c['outputTranscription'];
        final parts =
            (c['modelTurn'] is Map) ? (c['modelTurn'] as Map)['parts'] : null;
        if (parts is List) {
          for (final part in parts) {
            if (part is! Map || c['interrupted'] == true) continue;
            final blob = part['inlineData'];
            if (blob is! Map || blob['data'] is! String) continue;
            final type = blob['mimeType']?.toString() ?? '';
            final data = blob['data'] as String;
            if (type.startsWith('audio/pcm') &&
                (!type.contains('rate=') || type.contains('rate=24000')) &&
                data.length <= 350000 &&
                _pendingOutput < 24) {
              final audio = base64Decode(data);
              if (audio.isEmpty || audio.length > 262144 || audio.length.isOdd)
                continue;
              _pendingOutput++;
              unawaited(
                _audio('output', audio).whenComplete(() => _pendingOutput--),
              );
              _updateMeter(livePcmLevel(audio));
            }
          }
        }
        if (input is Map || output is Map || c['turnComplete'] == true) {
          setState(() {
            if (input is Map && input['text'] is String) {
              _inputTranscript = _append(
                _inputTranscript,
                input['text'] as String,
              );
            }
            if (output is Map && output['text'] is String) {
              _outputTranscript = _append(
                _outputTranscript,
                output['text'] as String,
              );
            }
            if (c['turnComplete'] == true) _storeTurn();
          });
        }
      }
      if (raw['goAway'] != null) {
        setState(
          () =>
              _status =
                  'Gemini is ending this session soon. Finish your current question.',
        );
      }
    } catch (_) {
      // Ignore malformed frames. Do not log private transcript, audio or credentials.
    }
  }

  String _append(String current, String value) {
    final combined = '$current$value';
    return combined.length > 6000 ? combined.substring(0, 6000) : combined;
  }

  void _storeTurn() {
    if (_inputTranscript.trim().isNotEmpty)
      _remember('You', _inputTranscript.trim());
    if (_outputTranscript.trim().isNotEmpty)
      _remember('Lecturer', _outputTranscript.trim());
    _inputTranscript = _outputTranscript = '';
  }

  void _remember(String from, String value) {
    _turns.add((from: from, value: value));
    if (_turns.length > 36) _turns.removeAt(0);
  }

  Future<void> _enableMic(int generation) async {
    try {
      await _native.invokeMethod<void>('startMic');
      if (!_current(generation)) return;
    } catch (_) {
      if (_current(generation)) {
        _muteWithoutEnding();
        setState(
          () => _status = 'Microphone unavailable. Type your question below.',
        );
      }
    }
  }

  void _muteWithoutEnding() {
    if (!_muted) {
      setState(() => _muted = true);
      unawaited(_audio('stopMic'));
      _send({
        'realtimeInput': {'audioStreamEnd': true},
      });
    }
  }

  Future<void> _previewExcerpt() async {
    final book = _book;
    final number = int.tryParse(_page.text.trim());
    if (book == null ||
        number == null ||
        number < 1 ||
        number > book.pageCount) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Choose a document and valid page.')),
      );
      return;
    }
    try {
      final page = await widget.repository.page(book.id, number - 1);
      if (!mounted) return;
      final excerpt = limitLiveExcerpt(page.text);
      await showDialog<void>(
        context: context,
        builder:
            (context) => AlertDialog(
              title: Text('${book.title} • ${page.label}'),
              content: SingleChildScrollView(
                child: SelectableText(
                  excerpt.isEmpty ? 'This page has no readable text.' : excerpt,
                ),
              ),
              actions: [
                TextButton(
                  onPressed: () => Navigator.of(context).pop(),
                  child: const Text('Close'),
                ),
              ],
            ),
      );
    } catch (_) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Could not open this page.')),
      );
    }
  }

  void _toggleMic() {
    if (_muted) {
      setState(() {
        _muted = false;
        _status = 'Connected • Microphone on';
      });
      unawaited(_enableMic(_generation));
    } else {
      _muteWithoutEnding();
      setState(() => _status = 'Connected • Microphone muted');
    }
  }

  void _updateMeter(double level) {
    final now = DateTime.now();
    if (now.difference(_meterAt) < const Duration(milliseconds: 100)) return;
    _meterAt = now;
    if (!mounted || !_connected) return;
    setState(() {
      _level = level;
      _samples.removeAt(0);
      _samples.add(level);
    });
    _meterReset?.cancel();
    _meterReset = Timer(const Duration(milliseconds: 240), () {
      if (mounted && _connected) {
        setState(() {
          _level = 0;
          _samples.fillRange(0, _samples.length, 0);
        });
      }
    });
  }

  void _submit() {
    final question = _question.text.trim();
    if (!_connected || question.isEmpty) return;
    _question.clear();
    setState(() {
      _storeTurn();
      _remember('You', question);
    });
    _send(liveTextFrame(question));
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final busy = _connected || _connect;
    final motion = !MediaQuery.of(context).disableAnimations;
    final transcripts = [
      ..._turns,
      if (_inputTranscript.isNotEmpty) (from: 'You', value: _inputTranscript),
      if (_outputTranscript.isNotEmpty)
        (from: 'Lecturer', value: _outputTranscript),
    ];
    return Scaffold(
      appBar: AppBar(title: const Text('Live voice lecturer')),
      body: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 680),
          child: ListView(
            padding: const EdgeInsets.all(18),
            children: [
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(_status, style: theme.textTheme.titleLarge),
                      const SizedBox(height: 8),
                      if (busy)
                        Semantics(
                          label: 'Live audio activity',
                          child:
                              !_connected || !motion
                                  ? LinearProgressIndicator(
                                    value:
                                        _connected
                                            ? (_level * 2.5)
                                                .clamp(0.0, 1.0)
                                                .toDouble()
                                            : (motion ? null : 0),
                                  )
                                  : SizedBox(
                                    height: 32,
                                    child: Row(
                                      children: [
                                        for (final sample in _samples)
                                          Expanded(
                                            child: Center(
                                              child: AnimatedContainer(
                                                duration: const Duration(
                                                  milliseconds: 85,
                                                ),
                                                width: 4,
                                                height:
                                                    3 +
                                                    28 *
                                                        (sample * 2.5)
                                                            .clamp(0.0, 1.0)
                                                            .toDouble(),
                                                decoration: BoxDecoration(
                                                  color:
                                                      theme.colorScheme.primary,
                                                  borderRadius:
                                                      BorderRadius.circular(4),
                                                ),
                                              ),
                                            ),
                                          ),
                                      ],
                                    ),
                                  ),
                        ),
                      const SizedBox(height: 8),
                      const Text(
                        'Optional online feature. Your own Gemini key and a compatible Live model are required. Provider limits and charges can apply.',
                      ),
                    ],
                  ),
                ),
              ),
              if (!busy) ...[
                const SizedBox(height: 12),
                TextField(
                  controller: _model,
                  onChanged: (_) => setState(() => _consent = false),
                  decoration: const InputDecoration(
                    labelText: 'Gemini Live model ID',
                  ),
                  maxLength: 80,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Use microphone'),
                  subtitle: const Text(
                    'Turn off to type your questions instead. Audio responses are still played.',
                  ),
                  value: _useMic,
                  onChanged:
                      (v) => setState(() {
                        _useMic = v;
                        _consent = false;
                      }),
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Share one document page'),
                  subtitle: const Text(
                    'Only the selected page label and up to 6,000 characters of extracted text go to Google.',
                  ),
                  value: _sharePage,
                  onChanged:
                      (v) => setState(() {
                        _sharePage = v;
                        _consent = false;
                      }),
                ),
                if (_sharePage) ...[
                  DropdownButtonFormField<LibraryBook>(
                    isExpanded: true,
                    value: _book,
                    decoration: const InputDecoration(labelText: 'Document'),
                    items:
                        _books
                            .map(
                              (b) => DropdownMenuItem(
                                value: b,
                                child: Text(
                                  b.title,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            )
                            .toList(),
                    onChanged:
                        (v) => setState(() {
                          _book = v;
                          _consent = false;
                          _page.text = '1';
                        }),
                  ),
                  const SizedBox(height: 8),
                  TextField(
                    controller: _page,
                    onChanged: (_) => setState(() => _consent = false),
                    keyboardType: TextInputType.number,
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    decoration: InputDecoration(
                      labelText: 'Page number (1–${_book?.pageCount ?? '…'})',
                    ),
                  ),
                  TextButton(
                    onPressed: _previewExcerpt,
                    child: const Text('Preview text to be shared'),
                  ),
                ],
                CheckboxListTile(
                  contentPadding: EdgeInsets.zero,
                  value: _consent,
                  title: const Text('I consent to this Gemini Live session'),
                  subtitle: Text(
                    'Google receives questions ${_useMic ? 'and microphone audio ' : ''}${_sharePage ? 'and the selected excerpt ' : ''}during this session. ReadForge keeps the transcript in memory only; Google’s handling is separate.',
                  ),
                  onChanged:
                      (value) => setState(() => _consent = value == true),
                ),
                FilledButton.icon(
                  onPressed: _consent ? _start : null,
                  icon: const Icon(Icons.graphic_eq),
                  label: const Text('Start Live session'),
                ),
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 12),
                  child: Text(
                    'If Live is unavailable, use document chat for a text tutor or open a saved document to listen offline.',
                  ),
                ),
              ],
              if (busy) ...[
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    if (_connected && _useMic)
                      OutlinedButton.icon(
                        onPressed: _toggleMic,
                        icon: Icon(
                          _muted ? Icons.mic_off_outlined : Icons.mic_none,
                        ),
                        label: Text(_muted ? 'Unmute' : 'Mute'),
                      ),
                    OutlinedButton.icon(
                      onPressed:
                          () => _end('Session ended. The microphone is off.'),
                      icon: const Icon(Icons.stop_circle_outlined),
                      label: const Text('End session'),
                    ),
                  ],
                ),
              ],
              if (_connected) ...[
                const SizedBox(height: 12),
                TextField(
                  controller: _question,
                  maxLength: 1200,
                  onSubmitted: (_) => _submit(),
                  decoration: InputDecoration(
                    labelText: 'Type a question',
                    suffixIcon: IconButton(
                      tooltip: 'Send question',
                      onPressed: _submit,
                      icon: const Icon(Icons.send),
                    ),
                  ),
                ),
              ],
              if (transcripts.isNotEmpty) ...[
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Session transcript',
                        style: theme.textTheme.titleMedium,
                      ),
                    ),
                    TextButton(
                      onPressed:
                          () => setState(() {
                            _turns.clear();
                            _inputTranscript = _outputTranscript = '';
                          }),
                      child: const Text('Clear'),
                    ),
                  ],
                ),
                for (final t in transcripts)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text(t.from),
                    subtitle: SelectableText(t.value),
                  ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
