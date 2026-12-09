import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../repository.dart';
import 'gemini_client.dart';
import 'premium_audio.dart';

class AiHub extends StatefulWidget {
  const AiHub({super.key, required this.repository, required this.narration});
  final ReadingRepository repository;
  final NarrationController narration;
  @override
  State<AiHub> createState() => _AiHubState();
}

class _AiHubState extends State<AiHub> {
  static const edition = int.fromEnvironment(
    'READFORGE_EDITION',
    defaultValue: 4,
  );
  static const vault = MethodChannel('readforge/credentials');
  static const study = MethodChannel('readforge/study');
  final _ask = TextEditingController(),
      _model = TextEditingController(text: defaultTextModel),
      _first = TextEditingController(text: '1'),
      _last = TextEditingController(text: '1');
  late Future<List<LibraryBook>> _library = widget.repository.list();
  LibraryBook? _book;
  AiMode _mode = AiMode.chat;
  AiOutput? _result;
  String? _error, _spokenResult;
  List<AiExcerpt> _lastExcerpts = [];
  final _answers = <int, int>{};
  final _savedCards = <int>{};
  bool _checking = false, _submitted = false, _noteSaved = false;
  @override
  void dispose() {
    for (final c in [_ask, _model, _first, _last]) {
      c.dispose();
    }
    super.dispose();
  }

  void _message(String text) {
    if (mounted)
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  String _failure(Object error, String fallback) => switch (error) {
    AiFailure() => error.message,
    PlatformException() => error.message ?? fallback,
    _ => fallback,
  };
  Future<void> _configure() async {
    final keyController = TextEditingController();
    final hasKey = await vault
        .invokeMethod<String>('get', {'provider': 'gemini'})
        .then((x) => x?.isNotEmpty ?? false)
        .catchError((Object _) => false);
    if (!mounted) {
      keyController.dispose();
      return;
    }
    final response = await showDialog<Map<String, String>>(
      context: context,
      builder:
          (context) => AlertDialog(
            title: const Text('Gemini credentials'),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    hasKey
                        ? 'An API key is stored locally. Enter a replacement or clear it.'
                        : 'Use your own Gemini API key. ReadForge stores it in Android’s encrypted vault and sends it only to Google Gemini.',
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: keyController,
                    obscureText: true,
                    autocorrect: false,
                    enableSuggestions: false,
                    decoration: const InputDecoration(
                      labelText: 'Gemini API key',
                    ),
                  ),
                ],
              ),
            ),
            actions: [
              if (hasKey)
                TextButton(
                  onPressed: () => Navigator.pop(context, {'action': 'clear'}),
                  child: const Text('Clear key'),
                ),
              TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('Cancel'),
              ),
              FilledButton(
                onPressed: () {
                  final value = keyController.text.trim();
                  if (value.isNotEmpty)
                    Navigator.pop(context, {'action': 'set', 'value': value});
                },
                child: const Text('Save key'),
              ),
            ],
          ),
    );
    // Wait until the dialog transition has disposed its TextField.
    Future<void>.delayed(
      const Duration(milliseconds: 450),
      keyController.dispose,
    );
    if (response == null) return;
    try {
      await vault.invokeMethod<void>(response['action']!, {
        'provider': 'gemini',
        'value': response['value'],
      });
      _message(
        response['action'] == 'clear'
            ? 'Gemini key removed.'
            : 'Gemini key saved on this device.',
      );
    } catch (e) {
      _message(_failure(e, 'Could not update the Gemini key.'));
    }
  }

  Future<void> _run() async {
    final book = _book,
        mode = _mode,
        question = _ask.text.trim(),
        model = _model.text.trim();
    if (book == null) {
      _message('Choose a document first.');
      return;
    }
    if (mode == AiMode.chat && question.isEmpty) {
      _message('Enter your question.');
      return;
    }
    final start = int.tryParse(_first.text), end = int.tryParse(_last.text);
    if (start == null ||
        end == null ||
        start < 1 ||
        end < start ||
        end > book.pageCount ||
        end - start >= 8) {
      _message(
        'Choose up to 8 consecutive entries between 1 and ${book.pageCount}.',
      );
      return;
    }
    if (!modelPattern.hasMatch(model)) {
      _message('Enter a valid Gemini model ID.');
      return;
    }
    setState(() {
      _checking = true;
      _error = null;
    });
    try {
      final key = await vault.invokeMethod<String>('get', {
        'provider': 'gemini',
      });
      if (key == null || key.isEmpty)
        throw const AiFailure('Set your Gemini API key before generating.');
      final pages = <ReaderPage>[];
      for (var page = start; page <= end; page++) {
        pages.add(await widget.repository.page(book.id, page - 1));
      }
      final excerpts = makeExcerpts(
        pages
            .map((p) => (index: p.index, label: p.label, text: p.text))
            .toList(),
      );
      if (excerpts.isEmpty)
        throw const AiFailure('Those entries do not contain readable text.');
      if (!mounted) return;
      final excerptBytes =
          utf8
              .encode(jsonEncode(excerpts.map((e) => e.payload).toList()))
              .length;
      final questionBytes = utf8.encode(limitUtf16(question, 1200)).length;
      final consent = await showDialog<bool>(
        context: context,
        builder:
            (context) => AlertDialog(
              title: const Text('Send selected excerpts to Google?'),
              content: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '${excerpts.length} excerpt(s), $excerptBytes bytes, plus your prompt ($questionBytes bytes) will be sent to Google Gemini. No original file or filename is transmitted.',
                    ),
                    const SizedBox(height: 10),
                    Text(
                      'Selected entries: ${excerpts.map((e) => e.label.isEmpty ? 'Entry ${e.page + 1}' : e.label).join(', ')}. Some entries may be cut short.',
                    ),
                    const SizedBox(height: 10),
                    for (final e in excerpts)
                      ExpansionTile(
                        tilePadding: EdgeInsets.zero,
                        title: Text(
                          e.label.isEmpty
                              ? 'Preview entry ${e.page + 1}'
                              : 'Preview ${e.label}',
                        ),
                        children: [
                          Padding(
                            padding: const EdgeInsets.only(bottom: 8),
                            child: SelectableText(e.text),
                          ),
                        ],
                      ),
                    const Text(
                      'Google processes the sent text under its provider terms. Avoid sharing private or restricted material. Charges or quotas depend on your key.',
                    ),
                  ],
                ),
              ),
              actions: [
                TextButton(
                  onPressed: () => Navigator.pop(context, false),
                  child: const Text('Keep on device'),
                ),
                FilledButton(
                  onPressed: () => Navigator.pop(context, true),
                  child: const Text('Send to Gemini'),
                ),
              ],
            ),
      );
      if (consent != true || !mounted) return;
      setState(() {
        _result = null;
        _spokenResult = null;
      });
      final answer = await GeminiClient().generate(
        key: key,
        model: model,
        mode: mode,
        question: question,
        excerpts: excerpts,
      );
      if (!mounted) return;
      setState(() {
        _result = answer;
        _spokenResult = null;
        _lastExcerpts = excerpts;
        _answers.clear();
        _savedCards.clear();
        _submitted = false;
        _noteSaved = false;
      });
    } catch (e) {
      if (mounted)
        setState(
          () => _error = _failure(e, 'Could not finish this study request.'),
        );
    } finally {
      if (mounted) setState(() => _checking = false);
    }
  }

  Future<void> _saveNote(AiOutput output) async {
    try {
      await study.invokeMethod<Object?>('addNote', {
        'title': output.title,
        'body': limitUtf16(output.noteBody, 10000),
        'documentId': _book?.id,
      });
      if (mounted) setState(() => _noteSaved = true);
      _message('Saved to your offline notebook.');
    } catch (e) {
      _message(_failure(e, 'Could not save to the offline notebook.'));
    }
  }

  Future<void> _saveCard(AiCard card, int index) async {
    try {
      await study.invokeMethod<Object?>('addCard', {
        'front': card.front,
        'back': card.back,
        'documentId': _book?.id,
      });
      if (mounted) setState(() => _savedCards.add(index));
      _message('Added to offline spaced repetition.');
    } catch (e) {
      _message(_failure(e, 'Could not save the flashcard.'));
    }
  }

  Future<void> _speak(AiOutput output) async {
    final narrator = widget.narration;
    if (_spokenResult == narrator.id && _spokenResult != null) {
      if (narrator.playing) {
        await narrator.pause();
      } else {
        await narrator.play();
      }
      return;
    }
    final body =
        output.turns.isEmpty
            ? output.body
            : output.turns.map((t) => '${t.person}: ${t.text}').join('\n\n');
    if (body.isEmpty) return;
    final id = 'study-result-${DateTime.now().microsecondsSinceEpoch}';
    try {
      await narrator.channel.invokeMethod<dynamic>('load', {
        'id': id,
        'title': output.title,
        'pages': [limitUtf16(body, 14000)],
        'totalPages': 1,
        'startPage': 0,
        'page': 0,
        'sentence': 0,
      });
      if (!mounted) return;
      setState(() => _spokenResult = id);
      await narrator.play();
    } catch (e) {
      _message(_failure(e, 'Could not read the result aloud.'));
    }
  }

  void _selectBook(LibraryBook? value) {
    setState(() {
      _book = value;
      _result = null;
      _error = null;
      final index = (value?.page ?? 0) + 1;
      _first.text = '$index';
      _last.text = '$index';
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(
        title: const Text('Document AI'),
        actions: [
          if (edition >= 3)
            IconButton(
              tooltip: 'Audio downloads',
              icon: const Icon(Icons.download_for_offline),
              onPressed:
                  () => Navigator.push(
                    context,
                    MaterialPageRoute<void>(
                      builder: (_) => const AudioDownloadsPage(),
                    ),
                  ),
            ),
          IconButton(
            tooltip: 'Gemini key',
            onPressed: _checking ? null : _configure,
            icon: const Icon(Icons.key),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Text('Learn from your pages', style: theme.textTheme.headlineSmall),
          const SizedBox(height: 6),
          const Text(
            'These tools are optional and online. The reader and your saved notes and cards work offline.',
          ),
          const SizedBox(height: 14),
          FutureBuilder<List<LibraryBook>>(
            future: _library,
            builder: (context, snapshot) {
              if (snapshot.hasError)
                return ListTile(
                  title: const Text('Could not open the library.'),
                  trailing: TextButton(
                    onPressed:
                        () =>
                            setState(() => _library = widget.repository.list()),
                    child: const Text('Retry'),
                  ),
                );
              if (!snapshot.hasData) return const LinearProgressIndicator();
              final books = snapshot.data!;
              if (books.isEmpty)
                return const Text('Import a document into the library first.');
              return DropdownButtonFormField<LibraryBook>(
                value: _book,
                isExpanded: true,
                decoration: const InputDecoration(labelText: 'Document'),
                items:
                    books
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
                onChanged: _checking ? null : _selectBook,
              );
            },
          ),
          const SizedBox(height: 12),
          DropdownButtonFormField<AiMode>(
            value: _mode,
            decoration: const InputDecoration(labelText: 'Learning mode'),
            items:
                AiMode.values
                    .where(
                      (m) =>
                          edition >= 3 ||
                          (m != AiMode.lecture && m != AiMode.podcast),
                    )
                    .map(
                      (m) => DropdownMenuItem(value: m, child: Text(m.label)),
                    )
                    .toList(),
            onChanged:
                _checking
                    ? null
                    : (m) => setState(() {
                      _mode = m ?? AiMode.chat;
                      _result = null;
                      _error = null;
                    }),
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                child: TextField(
                  controller: _first,
                  enabled: !_checking,
                  keyboardType: TextInputType.number,
                  decoration: const InputDecoration(labelText: 'First entry'),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: TextField(
                  controller: _last,
                  enabled: !_checking,
                  keyboardType: TextInputType.number,
                  decoration: const InputDecoration(labelText: 'Last entry'),
                ),
              ),
            ],
          ),
          if (_book != null)
            Text('${_book!.pageCount} entries available · select at most 8'),
          const SizedBox(height: 12),
          TextField(
            controller: _ask,
            enabled: !_checking,
            maxLength: 1200,
            minLines: 1,
            maxLines: 4,
            decoration: InputDecoration(
              labelText:
                  _mode == AiMode.chat
                      ? 'Your question'
                      : 'Optional learning focus',
            ),
          ),
          ExpansionTile(
            title: const Text('Provider and model'),
            children: [
              TextField(
                controller: _model,
                enabled: !_checking,
                autocorrect: false,
                decoration: const InputDecoration(
                  labelText: 'Gemini text model ID',
                ),
              ),
              TextButton(
                onPressed: _checking ? null : _configure,
                child: const Text('Configure Gemini API key'),
              ),
            ],
          ),
          const SizedBox(height: 12),
          FilledButton.icon(
            onPressed: _checking || _book == null ? null : _run,
            icon: const Icon(Icons.auto_awesome),
            label: Text(_checking ? 'Working…' : 'Review and generate'),
          ),
          if (_checking) const LinearProgressIndicator(),
          if (_error != null)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Text(
                _error!,
                style: TextStyle(color: theme.colorScheme.error),
              ),
            ),
          if (_result case final result?) ..._results(result, theme),
        ],
      ),
    );
  }

  List<Widget> _results(AiOutput output, ThemeData theme) => [
    const SizedBox(height: 18),
    Text(output.title, style: theme.textTheme.headlineSmall),
    const Padding(
      padding: EdgeInsets.symmetric(vertical: 8),
      child: Text(
        'AI-generated study material. Verify important claims against the original document.',
      ),
    ),
    if (output.body.isNotEmpty) SelectableText(output.body),
    if (output.citations.isNotEmpty)
      Wrap(
        spacing: 8,
        children: [
          for (final cite in output.citations)
            ActionChip(
              label: Text('Source $cite'),
              onPressed: () {
                final source = _lastExcerpts.firstWhere(
                  (e) => e.page + 1 == cite,
                );
                showDialog<void>(
                  context: context,
                  builder:
                      (context) => AlertDialog(
                        title: Text(
                          source.label.isEmpty ? 'Entry $cite' : source.label,
                        ),
                        content: SingleChildScrollView(
                          child: SelectableText(source.text),
                        ),
                        actions: [
                          TextButton(
                            onPressed: () => Navigator.pop(context),
                            child: const Text('Close'),
                          ),
                        ],
                      ),
                );
              },
            ),
        ],
      ),
    for (final (index, card) in output.cards.indexed)
      Card(
        child: ExpansionTile(
          title: Text(card.front),
          children: [
            Padding(
              padding: const EdgeInsets.all(12),
              child: Column(
                children: [
                  SelectableText(card.back),
                  TextButton(
                    onPressed:
                        _savedCards.contains(index)
                            ? null
                            : () => _saveCard(card, index),
                    child: Text(
                      _savedCards.contains(index) ? 'Saved' : 'Save for review',
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    for (final (index, q) in output.questions.indexed)
      Card(
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '${index + 1}. ${q.prompt}',
                style: theme.textTheme.titleMedium,
              ),
              for (final (i, label) in q.options.indexed)
                RadioListTile<int>(
                  value: i,
                  groupValue: _answers[index],
                  title: Text(label),
                  onChanged:
                      _submitted
                          ? null
                          : (answer) {
                            if (answer != null)
                              setState(() => _answers[index] = answer);
                          },
                ),
              if (_submitted)
                Text(
                  'Answer: ${q.options[q.answer]}${q.explanation.isEmpty ? '' : ' · ${q.explanation}'}',
                ),
            ],
          ),
        ),
      ),
    if (output.questions.isNotEmpty)
      if (_submitted)
        Text(
          '${output.questions.indexed.where((entry) => _answers[entry.$1] == entry.$2.answer).length} / ${output.questions.length} correct',
          style: theme.textTheme.titleLarge,
        )
      else
        FilledButton(
          onPressed:
              _answers.length != output.questions.length
                  ? null
                  : () => setState(() => _submitted = true),
          child: const Text('Mark my answers'),
        ),
    for (final turn in output.turns)
      Card(
        child: ListTile(
          title: Text(turn.person),
          subtitle: SelectableText(turn.text),
        ),
      ),
    if (output.turns.isNotEmpty ||
        (output.body.isNotEmpty && output.questions.isEmpty))
      AnimatedBuilder(
        animation: widget.narration,
        builder: (_, __) {
          final narrator = widget.narration;
          final current = narrator.id == _spokenResult && _spokenResult != null;
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              OutlinedButton.icon(
                onPressed: () => _speak(output),
                icon: Icon(
                  current && narrator.playing ? Icons.pause : Icons.headphones,
                ),
                label: Text(
                  current && narrator.playing
                      ? 'Pause result narration'
                      : 'Read aloud with installed voice',
                ),
              ),
              if (output.turns.isNotEmpty)
                const Text(
                  'Offline playback uses one installed voice and reads the speaker names.',
                ),
              if (current && narrator.error != null) Text(narrator.error!),
            ],
          );
        },
      ),
    if (edition >= 3 &&
        (output.turns.isNotEmpty ||
            (output.body.isNotEmpty && output.questions.isEmpty)))
      OutlinedButton.icon(
        onPressed:
            () => Navigator.push(
              context,
              MaterialPageRoute<void>(
                builder: (_) => PremiumAudioPage(output: output),
              ),
            ),
        icon: const Icon(Icons.graphic_eq),
        label: const Text('Generate premium MP3'),
      ),
    if (output.noteBody.isNotEmpty)
      OutlinedButton.icon(
        onPressed: _noteSaved ? null : () => _saveNote(output),
        icon: const Icon(Icons.save_alt),
        label: Text(_noteSaved ? 'Saved offline' : 'Save to offline notebook'),
      ),
  ];
}
