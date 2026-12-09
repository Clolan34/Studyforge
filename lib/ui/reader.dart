import 'package:flutter/material.dart';
import '../repository.dart';
import 'design.dart';
import 'player.dart';

enum _Paper { system, sepia, night }

class ReadForgeReader extends StatefulWidget {
  const ReadForgeReader({
    super.key,
    required this.repository,
    required this.narration,
    required this.book,
    this.initialPage,
    this.initialSentence,
  });
  final ReadingRepository repository;
  final NarrationController narration;
  final LibraryBook book;
  final int? initialPage, initialSentence;
  @override
  State<ReadForgeReader> createState() => _ReadForgeReaderState();
}

class _ReadForgeReaderState extends State<ReadForgeReader> {
  late int _page, _sentence;
  late Future<ReaderPage> _load;
  late Future<List<ReaderMark>> _marks;
  late bool _followVoice;
  final _readScroll = ScrollController();
  final _highlight = GlobalKey(debugLabel: 'readforge-spoken-segment');
  bool _immersive = false, _seeking = false;
  double? _sliderPage;
  double _font = 18;
  _Paper _paper = _Paper.system;
  String? _lastHighlight;

  ReadingRepository get repo => widget.repository;
  NarrationController get voice => widget.narration;
  LibraryBook get book => widget.book;
  int get _lastPage => book.pageCount > 0 ? book.pageCount - 1 : 0;
  int _clamp(int n) => n.clamp(0, _lastPage).toInt();

  @override
  void initState() {
    super.initState();
    _page = _clamp(widget.initialPage ?? book.page);
    _sentence = widget.initialSentence ?? book.sentence;
    _load = repo.page(book.id, _page);
    _marks = repo.marks(book.id);
    _followVoice =
        voice.id != book.id ||
        (voice.page == _page && voice.sentence == _sentence);
    voice.addListener(_onNarration);
  }

  @override
  void dispose() {
    voice.removeListener(_onNarration);
    _readScroll.dispose();
    super.dispose();
  }

  void _onNarration() {
    if (!mounted || !_followVoice || voice.id != book.id || _seeking) return;
    final target = _clamp(voice.page);
    if (target != _page) {
      setState(() {
        _page = target;
        _sentence = voice.sentence;
        _load = repo.page(book.id, target);
        _lastHighlight = null;
      });
      _resetScroll();
    } else if (_sentence != voice.sentence) {
      setState(() => _sentence = voice.sentence);
    }
  }

  void _resetScroll() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && _readScroll.hasClients) _readScroll.jumpTo(0);
    });
  }

  Future<void> _go(int to, [int sentence = 0]) async {
    if (_seeking) return;
    final p = _clamp(to);
    if (p == _page && sentence == _sentence) return;
    setState(() {
      _page = p;
      _sentence = sentence;
      _load = repo.page(book.id, p);
      _sliderPage = null;
      _lastHighlight = null;
      _seeking = true;
      _followVoice = true;
    });
    _resetScroll();
    try {
      await repo.setProgress(book.id, p, sentence);
      if (voice.id == book.id) await voice.seek(p, sentence);
    } catch (error) {
      if (mounted)
        say(
          context,
          safeFailure(
            error,
            'Opened the page, but could not save its position.',
          ),
        );
    } finally {
      if (mounted) setState(() => _seeking = false);
    }
  }

  Future<void> _readAloud() async {
    final useExactPosition = !_followVoice;
    _followVoice = true;
    await toggleNarration(
      context,
      voice,
      book,
      _page,
      _sentence,
      useExactPosition: useExactPosition,
    );
  }

  Future<void> _addBookmark() async {
    final here = _page, word = _sentence;
    try {
      final all = await repo.marks(book.id);
      final existing =
          all
              .where(
                (m) => m.page == here && m.sentence == word && m.note.isEmpty,
              )
              .firstOrNull;
      if (existing == null) {
        await repo.addMark(book.id, here, word, '');
      } else {
        await repo.removeMark(book.id, existing.id);
      }
      if (mounted) {
        setState(() {
          _marks = repo.marks(book.id);
        });
        say(
          context,
          existing == null ? 'Bookmark saved.' : 'Bookmark removed.',
        );
      }
    } catch (_) {
      if (mounted) say(context, 'Could not update the bookmark.');
    }
  }

  Future<void> _addNote() async {
    final here = _page, word = _sentence;
    var draft = '';
    final note = await showDialog<String>(
      context: context,
      builder:
          (ctx) => AlertDialog(
            title: Text('Note · Page ${here + 1}'),
            content: TextFormField(
              autofocus: true,
              minLines: 3,
              maxLines: 6,
              maxLength: 4000,
              onChanged: (n) => draft = n,
              decoration: const InputDecoration(
                labelText: 'Your notes',
                alignLabelWithHint: true,
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx),
                child: const Text('Cancel'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(ctx, draft.trim()),
                child: const Text('Save note'),
              ),
            ],
          ),
    );
    if (!mounted || note == null || note.isEmpty) return;
    try {
      await repo.addMark(book.id, here, word, note);
      if (mounted) {
        setState(() {
          _marks = repo.marks(book.id);
        });
        say(context, 'Note saved to your notebook.');
      }
    } catch (_) {
      if (mounted) say(context, 'Could not save this note.');
    }
  }

  Future<void> _search() async {
    final found = await showModalBottomSheet<ReaderPage>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      showDragHandle: true,
      sheetAnimationStyle: quietSheet(context),
      builder: (ctx) => _DocumentSearch(repo: repo, book: book),
    );
    if (mounted && found != null) await _go(found.index);
  }

  Future<void> _contents() async {
    final load = repo.contents(book.id);
    final selected = await showModalBottomSheet<ReaderPage>(
      context: context,
      useSafeArea: true,
      showDragHandle: true,
      sheetAnimationStyle: quietSheet(context),
      isScrollControlled: true,
      builder:
          (ctx) => _SheetBody(
            header: 'Contents',
            body: FutureBuilder<List<ReaderPage>>(
              future: load,
              builder: (ctx, view) {
                if (view.hasError)
                  return const Center(
                    child: Text('Could not load the document sections.'),
                  );
                if (!view.hasData)
                  return const Align(
                    alignment: Alignment.topCenter,
                    child: ForgeLoading('Finding document sections…'),
                  );
                final items = view.data!;
                if (items.isEmpty)
                  return const Center(
                    child: Text(
                      'No named sections. Use the page controls to move through this file.',
                    ),
                  );
                return ListView.separated(
                  itemCount: items.length,
                  separatorBuilder: (_, _) => const Divider(height: 1),
                  itemBuilder: (_, i) {
                    final p = items[i];
                    return ListTile(
                      leading: const Icon(Icons.book_outlined),
                      title: Text(
                        p.title.trim().isEmpty
                            ? 'Page ${p.index + 1}'
                            : p.title,
                      ),
                      subtitle: Text(
                        p.label.trim().isEmpty
                            ? 'Page ${p.index + 1}'
                            : p.label,
                      ),
                      onTap: () => Navigator.pop(ctx, p),
                    );
                  },
                );
              },
            ),
          ),
    );
    if (mounted && selected != null) await _go(selected.index);
  }

  Future<void> _saved() async {
    final selected = await showModalBottomSheet<ReaderMark>(
      context: context,
      useSafeArea: true,
      showDragHandle: true,
      sheetAnimationStyle: quietSheet(context),
      isScrollControlled: true,
      builder: (ctx) => _MarkSheet(repo: repo, book: book),
    );
    if (mounted)
      setState(() {
        _marks = repo.marks(book.id);
      });
    if (mounted && selected != null)
      await _go(selected.page, selected.sentence);
  }

  Future<void> _appearance() async {
    double font = _font;
    _Paper paper = _paper;
    await showModalBottomSheet<void>(
      context: context,
      useSafeArea: true,
      showDragHandle: true,
      sheetAnimationStyle: quietSheet(context),
      isScrollControlled: true,
      builder:
          (ctx) => StatefulBuilder(
            builder:
                (ctx, redraw) => Padding(
                  padding: const EdgeInsets.fromLTRB(20, 0, 20, 22),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'Reading appearance',
                        style: Theme.of(ctx).textTheme.titleLarge,
                      ),
                      const SizedBox(height: 11),
                      Text('Text size • ${font.round()}'),
                      Slider(
                        value: font,
                        min: 14,
                        max: 32,
                        divisions: 9,
                        semanticFormatterCallback:
                            (v) => '${v.round()} point text',
                        onChanged: (v) {
                          redraw(() => font = v);
                          if (mounted) setState(() => _font = v);
                        },
                      ),
                      Wrap(
                        spacing: 8,
                        runSpacing: 5,
                        children: [
                          for (final p in _Paper.values)
                            ChoiceChip(
                              label: Text(switch (p) {
                                _Paper.system => 'App theme',
                                _Paper.sepia => 'Sepia',
                                _Paper.night => 'Night',
                              }),
                              selected: paper == p,
                              onSelected: (_) {
                                redraw(() => paper = p);
                                if (mounted) setState(() => _paper = p);
                              },
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
          ),
    );
  }

  ({Color paper, Color ink, Color highlight, Color highlightedInk}) _colors(
    BuildContext context,
  ) {
    final c = Theme.of(context).colorScheme;
    return switch (_paper) {
      _Paper.system => (
        paper: c.surface,
        ink: c.onSurface,
        highlight: c.primaryContainer,
        highlightedInk: c.onPrimaryContainer,
      ),
      _Paper.sepia => (
        paper: const Color(0xfffff3d9),
        ink: const Color(0xff332316),
        highlight: const Color(0xfff4d586),
        highlightedInk: const Color(0xff241949),
      ),
      _Paper.night => (
        paper: const Color(0xff080f21),
        ink: const Color(0xffeceffa),
        highlight: const Color(0xff463569),
        highlightedInk: Colors.white,
      ),
    };
  }

  void _scrollToSpoken(String spoken, int index, int total) {
    final id = '$_page:${voice.sentence}:$spoken';
    if (id == _lastHighlight) return;
    _lastHighlight = id;
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      if (!mounted || _lastHighlight != id || !_readScroll.hasClients) return;
      final target = _highlight.currentContext;
      if (target != null) {
        await Scrollable.ensureVisible(
          target,
          alignment: .24,
          duration: quietMotion(context, 280),
        );
      } else if (total > 1) {
        final offset =
            _readScroll.position.maxScrollExtent * index / (total - 1);
        final duration = quietMotion(context, 280);
        if (duration == Duration.zero) {
          _readScroll.jumpTo(offset);
        } else {
          await _readScroll.animateTo(
            offset,
            duration: duration,
            curve: Curves.easeOutCubic,
          );
        }
        final realized = _highlight.currentContext;
        if (mounted && _lastHighlight == id && realized != null) {
          await Scrollable.ensureVisible(
            realized,
            alignment: .24,
            duration: quietMotion(context),
          );
        }
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    final c = t.colorScheme;
    final palette = _colors(context);
    return Scaffold(
      appBar: AppBar(
        title: Text(
          _immersive ? 'Reading mode' : book.title,
          overflow: TextOverflow.ellipsis,
          style: t.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w800),
        ),
        actions: [
          if (!_immersive) ...[
            IconButton(
              tooltip: 'Search document',
              onPressed: _search,
              icon: const Icon(Icons.search_rounded),
            ),
            FutureBuilder<List<ReaderMark>>(
              future: _marks,
              builder: (ctx, view) {
                final saved =
                    view.data?.any(
                      (m) =>
                          m.page == _page &&
                          m.sentence == _sentence &&
                          m.note.isEmpty,
                    ) ??
                    false;
                return IconButton(
                  tooltip: saved ? 'Remove bookmark' : 'Add bookmark',
                  onPressed: _addBookmark,
                  icon: Icon(
                    saved
                        ? Icons.bookmark_rounded
                        : Icons.bookmark_add_outlined,
                    color: saved ? c.primary : null,
                  ),
                );
              },
            ),
          ],
          IconButton(
            tooltip: _immersive ? 'Exit reading mode' : 'Enter reading mode',
            onPressed: () => setState(() => _immersive = !_immersive),
            icon: Icon(
              _immersive
                  ? Icons.fullscreen_exit_rounded
                  : Icons.fullscreen_rounded,
            ),
          ),
          if (!_immersive)
            PopupMenuButton<String>(
              tooltip: 'Reading options',
              onSelected: (a) {
                switch (a) {
                  case 'contents':
                    _contents();
                    break;
                  case 'marks':
                    _saved();
                    break;
                  case 'note':
                    _addNote();
                    break;
                  case 'appears':
                    _appearance();
                    break;
                  case 'player':
                    openPlayer(
                      context,
                      book,
                      voice,
                      page: _page,
                      sentence: _sentence,
                    );
                    break;
                }
              },
              itemBuilder:
                  (_) => const [
                    PopupMenuItem(
                      value: 'contents',
                      child: Text('Table of contents'),
                    ),
                    PopupMenuItem(
                      value: 'marks',
                      child: Text('Saved bookmarks and notes'),
                    ),
                    PopupMenuItem(value: 'note', child: Text('Add a note')),
                    PopupMenuItem(
                      value: 'appears',
                      child: Text('Reading appearance'),
                    ),
                    PopupMenuItem(value: 'player', child: Text('Audio player')),
                  ],
            ),
        ],
      ),
      body: ColoredBox(
        color: palette.paper,
        child: ForgeWidth(
          max: 730,
          child: GestureDetector(
            behavior: HitTestBehavior.translucent,
            onHorizontalDragEnd: (m) {
              final n = m.primaryVelocity ?? 0;
              if (n.abs() > 500) _go(_page + (n < 0 ? 1 : -1));
            },
            child: FutureBuilder<ReaderPage>(
              future: _load,
              builder: (context, view) {
                if (view.hasError)
                  return ListView(
                    padding: const EdgeInsets.all(17),
                    children: [
                      ForgeBlank(
                        icon: Icons.article_outlined,
                        title: 'This page could not be opened',
                        body: safeFailure(
                          view.error!,
                          'The local document text may be unavailable.',
                        ),
                        label: 'Retry page',
                        onAction:
                            () => setState(() {
                              _load = repo.page(book.id, _page);
                            }),
                      ),
                    ],
                  );
                if (!view.hasData || view.data!.index != _page) {
                  return const Padding(
                    padding: EdgeInsets.all(17),
                    child: ForgeLoading('Opening page…'),
                  );
                }
                final data = view.data!;
                return ListenableBuilder(
                  listenable: voice,
                  builder: (context, _) {
                    final spoken =
                        _followVoice &&
                                voice.id == book.id &&
                                voice.page == _page
                            ? voice.sentenceText?.trim()
                            : null;
                    final blocks = _paragraphs(data.text);
                    final highlight =
                        spoken == null || spoken.isEmpty
                            ? -1
                            : blocks.indexWhere((b) => b.contains(spoken));
                    if (voice.playing && spoken != null && highlight >= 0)
                      _scrollToSpoken(spoken, highlight, blocks.length);
                    return ListView.builder(
                      controller: _readScroll,
                      key: ValueKey(data.index),
                      padding: EdgeInsets.fromLTRB(
                        _immersive ? 25 : 19,
                        14,
                        _immersive ? 25 : 19,
                        34,
                      ),
                      itemCount: blocks.length + 1,
                      itemBuilder: (context, i) {
                        if (i == 0)
                          return Padding(
                            padding: const EdgeInsets.only(bottom: 13),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                ForgeKicker(
                                  data.label.trim().isEmpty
                                      ? 'Page ${_page + 1}'
                                      : data.label,
                                  color: palette.ink.withValues(alpha: .78),
                                ),
                                const SizedBox(height: 7),
                                if (data.title.trim().isNotEmpty)
                                  Text(
                                    data.title,
                                    style: t.textTheme.headlineSmall?.copyWith(
                                      color: palette.ink,
                                      height: 1.24,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                if (blocks.isEmpty)
                                  Padding(
                                    padding: const EdgeInsets.only(top: 12),
                                    child: Text(
                                      'No readable text was extracted on this page.',
                                      style: TextStyle(color: palette.ink),
                                    ),
                                  ),
                                if (highlight < 0 &&
                                    spoken?.isNotEmpty == true &&
                                    voice.playing)
                                  Padding(
                                    padding: const EdgeInsets.only(top: 8),
                                    child: Text(
                                      'Reading aloud: $spoken',
                                      maxLines: 2,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(
                                        color: palette.ink,
                                        fontSize: 13,
                                        fontStyle: FontStyle.italic,
                                      ),
                                    ),
                                  ),
                              ],
                            ),
                          );
                        final at = i - 1;
                        final full = blocks[at];
                        final h =
                            at == highlight && spoken != null
                                ? full.indexOf(spoken)
                                : -1;
                        final base = TextStyle(
                          fontSize: _font,
                          height: 1.62,
                          color: palette.ink,
                          fontFamily: 'serif',
                          letterSpacing: .08,
                        );
                        return Padding(
                          key: h >= 0 ? _highlight : null,
                          padding: const EdgeInsets.only(bottom: 13),
                          child:
                              h < 0
                                  ? SelectableText(full, style: base)
                                  : SelectableText.rich(
                                    TextSpan(
                                      style: base,
                                      children: [
                                        TextSpan(text: full.substring(0, h)),
                                        TextSpan(
                                          text: spoken,
                                          style: TextStyle(
                                            color: palette.highlightedInk,
                                            backgroundColor: palette.highlight,
                                          ),
                                        ),
                                        TextSpan(
                                          text: full.substring(
                                            h + spoken!.length,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                        );
                      },
                    );
                  },
                );
              },
            ),
          ),
        ),
      ),
      bottomNavigationBar: SafeArea(
        top: false,
        child: ForgeWidth(
          max: 730,
          shrinkHeight: true,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (!_immersive)
                ListenableBuilder(
                  listenable: voice,
                  builder: (context, _) {
                    final active =
                        voice.id == book.id &&
                        voice.playing &&
                        voice.page == _page;
                    return Padding(
                      padding: const EdgeInsets.fromLTRB(13, 6, 13, 2),
                      child: Row(
                        children: [
                          Expanded(
                            child: FilledButton.tonalIcon(
                              onPressed: _seeking ? null : _readAloud,
                              icon: Icon(
                                active
                                    ? Icons.pause_rounded
                                    : Icons.play_arrow_rounded,
                              ),
                              label: Text(
                                active ? 'Pause reading' : 'Read aloud',
                              ),
                            ),
                          ),
                          IconButton(
                            tooltip: 'Expand audio player',
                            onPressed:
                                () => openPlayer(
                                  context,
                                  book,
                                  voice,
                                  page: _page,
                                  sentence: _sentence,
                                ),
                            icon: const Icon(Icons.graphic_eq_rounded),
                          ),
                          IconButton(
                            tooltip: 'Add note',
                            onPressed: _addNote,
                            icon: const Icon(Icons.note_add_outlined),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              Padding(
                padding: const EdgeInsets.fromLTRB(5, 3, 5, 4),
                child: Row(
                  children: [
                    IconButton(
                      tooltip: 'Previous page',
                      onPressed:
                          _page > 0 && !_seeking ? () => _go(_page - 1) : null,
                      icon: const Icon(Icons.chevron_left_rounded),
                    ),
                    Expanded(
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            'Page ${(_sliderPage ?? _page.toDouble()).round() + 1} of ${book.pageCount}',
                            style: t.textTheme.labelMedium,
                          ),
                          if (_lastPage > 0)
                            SizedBox(
                              height: 26,
                              child: Slider(
                                semanticFormatterCallback:
                                    (v) => 'Page ${v.round() + 1}',
                                value:
                                    (_sliderPage ?? _page.toDouble())
                                        .clamp(0.0, _lastPage.toDouble())
                                        .toDouble(),
                                min: 0,
                                max: _lastPage.toDouble(),
                                divisions: _lastPage <= 200 ? _lastPage : null,
                                onChanged:
                                    _seeking
                                        ? null
                                        : (v) =>
                                            setState(() => _sliderPage = v),
                                onChangeEnd: (v) {
                                  setState(() => _sliderPage = null);
                                  _go(v.round());
                                },
                              ),
                            ),
                        ],
                      ),
                    ),
                    IconButton(
                      tooltip: 'Next page',
                      onPressed:
                          _page < _lastPage && !_seeking
                              ? () => _go(_page + 1)
                              : null,
                      icon: const Icon(Icons.chevron_right_rounded),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

List<String> _paragraphs(String body) {
  final clean = body.trim();
  if (clean.isEmpty) return const [];
  final paragraphs = <String>[];
  for (final raw in clean.split(RegExp(r'\r?\n\s*\r?\n'))) {
    var part = raw.trim();
    while (part.length > 2000) {
      final mark = part.lastIndexOf(RegExp(r'[.?!]\s|\n'), 1800);
      final space = mark > 900 ? mark + 1 : part.lastIndexOf(' ', 1800);
      final split = space > 900 ? space : 1800;
      paragraphs.add(part.substring(0, split).trimRight());
      part = part.substring(split).trimLeft();
    }
    if (part.isNotEmpty) paragraphs.add(part);
  }
  return paragraphs;
}

class _SheetBody extends StatelessWidget {
  const _SheetBody({required this.header, required this.body, this.top});
  final String header;
  final Widget body;
  final Widget? top;
  @override
  Widget build(BuildContext context) => Padding(
    padding: EdgeInsets.only(bottom: MediaQuery.of(context).viewInsets.bottom),
    child: FractionallySizedBox(
      heightFactor: .8,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(15, 0, 15, 10),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              header,
              style: Theme.of(
                context,
              ).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800),
            ),
            const SizedBox(height: 10),
            if (top != null) ...[top!, const SizedBox(height: 7)],
            Expanded(child: body),
          ],
        ),
      ),
    ),
  );
}

class _DocumentSearch extends StatefulWidget {
  const _DocumentSearch({required this.repo, required this.book});
  final ReadingRepository repo;
  final LibraryBook book;
  @override
  State<_DocumentSearch> createState() => _DocumentSearchState();
}

class _DocumentSearchState extends State<_DocumentSearch> {
  final controller = TextEditingController();
  Future<List<ReaderPage>>? result;
  void find() {
    final q = controller.text.trim();
    if (q.isEmpty) return;
    final request = widget.repo.search(widget.book.id, q);
    setState(() {
      result = request;
    });
  }

  @override
  void dispose() {
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => _SheetBody(
    header: 'Search document',
    top: TextField(
      controller: controller,
      autofocus: true,
      maxLength: 180,
      textInputAction: TextInputAction.search,
      onSubmitted: (_) => find(),
      decoration: InputDecoration(
        labelText: 'Find a word or phrase',
        border: const OutlineInputBorder(),
        counterText: '',
        suffixIcon: IconButton(
          tooltip: 'Find in document',
          onPressed: find,
          icon: const Icon(Icons.search_rounded),
        ),
      ),
    ),
    body: FutureBuilder<List<ReaderPage>>(
      future: result,
      builder: (context, view) {
        if (result == null)
          return const Padding(
            padding: EdgeInsets.all(12),
            child: Text('Searches all available extracted text.'),
          );
        if (view.connectionState == ConnectionState.waiting)
          return const Align(
            alignment: Alignment.topCenter,
            child: ForgeLoading('Searching your document…'),
          );
        if (view.hasError)
          return const Center(child: Text('Could not search this document.'));
        final matches = view.data ?? const <ReaderPage>[];
        if (matches.isEmpty)
          return const Center(child: Text('No matching text found.'));
        return ListView.separated(
          itemCount: matches.length,
          separatorBuilder: (_, _) => const Divider(height: 1),
          itemBuilder: (context, i) {
            final hit = matches[i];
            return ListTile(
              leading: const Icon(Icons.find_in_page_outlined),
              title: Text(
                'Page ${hit.index + 1} • ${hit.title}',
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
              subtitle: Text(
                hit.text,
                maxLines: 3,
                overflow: TextOverflow.ellipsis,
              ),
              onTap: () => Navigator.pop(context, hit),
            );
          },
        );
      },
    ),
  );
}

class _MarkSheet extends StatefulWidget {
  const _MarkSheet({required this.repo, required this.book});
  final ReadingRepository repo;
  final LibraryBook book;

  @override
  State<_MarkSheet> createState() => _MarkSheetState();
}

class _MarkSheetState extends State<_MarkSheet> {
  late Future<List<ReaderMark>> saved = widget.repo.marks(widget.book.id);
  Future<void> remove(ReaderMark m) async {
    try {
      await widget.repo.removeMark(widget.book.id, m.id);
      if (mounted)
        setState(() {
          saved = widget.repo.marks(widget.book.id);
        });
    } catch (_) {
      if (mounted) say(context, 'Could not remove the saved item.');
    }
  }

  @override
  Widget build(BuildContext context) => _SheetBody(
    header: 'Bookmarks and notes',
    body: FutureBuilder<List<ReaderMark>>(
      future: saved,
      builder: (context, view) {
        if (view.hasError)
          return const Center(
            child: Text('Could not read bookmarks and notes.'),
          );
        if (!view.hasData)
          return const Align(
            alignment: Alignment.topCenter,
            child: ForgeLoading('Loading saved items…'),
          );
        final items = view.data!;
        if (items.isEmpty)
          return const Center(
            child: Text('Nothing saved for this document yet.'),
          );
        return ListView.builder(
          itemCount: items.length,
          itemBuilder: (context, i) {
            final m = items[i];
            return ListTile(
              leading: Icon(
                m.note.isEmpty
                    ? Icons.bookmark_rounded
                    : Icons.sticky_note_2_outlined,
              ),
              title: Text(
                m.note.isEmpty ? 'Bookmark' : m.note,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
              subtitle: Text('Page ${m.page + 1} • Sentence ${m.sentence + 1}'),
              trailing: IconButton(
                tooltip: 'Remove saved item',
                icon: const Icon(Icons.delete_outline),
                onPressed: () => remove(m),
              ),
              onTap: () => Navigator.pop(context, m),
            );
          },
        );
      },
    ),
  );
}
