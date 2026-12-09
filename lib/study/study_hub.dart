import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../repository.dart';
import 'study_bridge.dart';

class StudyHub extends StatefulWidget {
  const StudyHub({
    super.key,
    required this.repository,
    this.bridge = const StudyBridge(),
    this.edition = 4,
  });
  final ReadingRepository repository;
  final StudyBridge bridge;
  final int edition;

  @override
  State<StudyHub> createState() => _StudyHubState();
}

class _StudyHubState extends State<StudyHub> {
  StudyRecord? data;
  String? problem;
  List<LibraryBook> books = const [];
  Timer? ticker;
  final clock = Stopwatch();
  int minutes = 25;
  bool changing = false;
  int? revealed;
  final focusLabel = TextEditingController();
  StudyBridge get bridge => widget.bridge;

  @override
  void initState() {
    super.initState();
    unawaited(reload());
    unawaited(
      widget.repository
          .list()
          .then((v) {
            if (mounted) setState(() => books = v);
          })
          .catchError((Object _) {}),
    );
  }

  @override
  void dispose() {
    ticker?.cancel();
    focusLabel.dispose();
    super.dispose();
  }

  StudyRecord? get running {
    final raw = data?['timer'];
    return raw is Map ? StudyRecord.from(raw) : null;
  }

  Future<void> reload() async {
    try {
      final result = await bridge.snapshot();
      if (!mounted) return;
      clock
        ..reset()
        ..start();
      setState(() {
        data = result;
        problem = null;
      });
      ticker?.cancel();
      if (running != null && widget.edition >= 4) {
        ticker = Timer.periodic(const Duration(seconds: 1), (_) {
          if (mounted) setState(() {});
        });
      }
    } catch (e) {
      if (mounted) setState(() => problem = _message(e));
    }
  }

  Future<void> change(Future<dynamic> Function() action) async {
    if (changing) return;
    setState(() => changing = true);
    try {
      await action();
      await reload();
    } catch (e) {
      if (mounted) _toast(context, _message(e));
    } finally {
      if (mounted) setState(() => changing = false);
    }
  }

  List<StudyRecord> records(String group) {
    final raw = data?[group];
    return raw is List
        ? raw.whereType<Map>().map(StudyRecord.from).toList()
        : [];
  }

  String? bookTitle(dynamic id) {
    if (id is! String) return null;
    for (final b in books) {
      if (b.id == id) return b.title;
    }
    return null;
  }

  Future<void> note([StudyRecord? row]) async {
    final input = await _ask(
      context,
      row == null ? 'New revision note' : 'Edit revision note',
      [
        _Input('Title', 140, initial: row?['title'] as String? ?? ''),
        _Input(
          'Revision notes',
          32000,
          initial: row?['body'] as String? ?? '',
          lines: 7,
        ),
      ],
      books: row == null ? books : const [],
    );
    if (input == null || !mounted) return;
    await change(
      () =>
          row == null
              ? bridge.addNote(
                title: input.values[0],
                body: input.values[1],
                documentId: input.document,
              )
              : bridge.invoke('editNote', {
                'id': row['id'],
                'title': input.values[0],
                'body': input.values[1],
              }),
    );
  }

  Future<void> card([StudyRecord? row]) async {
    final input = await _ask(
      context,
      row == null ? 'New flashcard' : 'Edit flashcard',
      [
        _Input(
          'Question',
          1400,
          initial: row?['front'] as String? ?? '',
          lines: 3,
        ),
        _Input(
          'Answer',
          4000,
          initial: row?['back'] as String? ?? '',
          lines: 4,
        ),
      ],
      books: row == null ? books : const [],
    );
    if (input == null || !mounted) return;
    await change(
      () =>
          row == null
              ? bridge.addCard(
                front: input.values[0],
                back: input.values[1],
                documentId: input.document,
              )
              : bridge.invoke('editCard', {
                'id': row['id'],
                'front': input.values[0],
                'back': input.values[1],
              }),
    );
  }

  Future<void> goal([StudyRecord? row]) async {
    final field = await _ask(
      context,
      row == null ? 'New study goal' : 'Edit study goal',
      [_Input('Goal', 220, initial: row?['title'] as String? ?? '')],
    );
    if (field == null || !mounted) return;
    await change(
      () => bridge.invoke(row == null ? 'addGoal' : 'editGoal', {
        'id': row?['id'],
        'title': field.values.first,
      }),
    );
  }

  Future<void> remove(
    String action,
    StudyRecord row,
    String description,
  ) async {
    if (await _confirm(
          context,
          'Delete $description?',
          'This removes the local item.',
        ) &&
        mounted) {
      await change(() => bridge.invoke(action, {'id': row['id']}));
    }
  }

  Future<void> newMap() async {
    final ask = await _ask(context, 'New mind map', [
      const _Input('Central idea', 100),
    ]);
    if (ask == null || !mounted) return;
    await change(() => bridge.invoke('addMap', {'title': ask.values.first}));
  }

  @override
  Widget build(BuildContext context) {
    final advanced = widget.edition >= 4;
    return DefaultTabController(
      length: advanced ? 5 : 2,
      child: Scaffold(
        appBar: AppBar(
          title: const Text('Study studio'),
          actions: [
            IconButton(
              tooltip: 'Refresh study data',
              onPressed: reload,
              icon: const Icon(Icons.refresh),
            ),
          ],
          bottom: TabBar(
            isScrollable: true,
            tabs: [
              const Tab(text: 'Revision'),
              const Tab(text: 'Flashcards'),
              if (advanced) ...const [
                Tab(text: 'Focus'),
                Tab(text: 'Mind maps'),
                Tab(text: 'Insights'),
              ],
            ],
          ),
        ),
        body:
            problem != null && data == null
                ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(problem!, textAlign: TextAlign.center),
                        TextButton(
                          onPressed: reload,
                          child: const Text('Retry'),
                        ),
                      ],
                    ),
                  ),
                )
                : data == null
                ? const Center(child: CircularProgressIndicator())
                : TabBarView(
                  children: [
                    revision(),
                    flashcards(),
                    if (advanced) ...[focus(), maps(), stats()],
                  ],
                ),
      ),
    );
  }

  Widget revision() {
    final rows = records('notes');
    final goals = records('goals');
    return _studyList([
      _Heading(
        'Revision notebook',
        'Keep your own explanations and practice questions alongside your reading.',
        FilledButton.icon(
          onPressed: changing ? null : () => note(),
          icon: const Icon(Icons.add),
          label: const Text('Note'),
        ),
      ),
      if (rows.isEmpty)
        const _Empty(
          'No notes yet. Add a revision note manually or save a useful lecturer answer.',
        ),
      for (final item in rows)
        Card(
          child: ListTile(
            title: Text(_s(item, 'title')),
            subtitle: Text(
              [
                if (bookTitle(item['documentId']) case final title?) title,
                _s(item, 'body'),
              ].join('\n'),
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
            ),
            onTap: () => note(item),
            trailing: IconButton(
              tooltip: 'Delete note',
              onPressed: () => remove('deleteNote', item, 'note'),
              icon: const Icon(Icons.delete_outline),
            ),
          ),
        ),
      const SizedBox(height: 10),
      _Heading(
        'Study goals',
        'Track specific tasks you plan to finish.',
        OutlinedButton.icon(
          onPressed: changing ? null : () => goal(),
          icon: const Icon(Icons.add),
          label: const Text('Goal'),
        ),
      ),
      if (goals.isEmpty) const _Empty('No goals yet. Add your next step.'),
      for (final item in goals)
        Card(
          child: ListTile(
            leading: Checkbox(
              value: item['done'] == true,
              onChanged:
                  changing
                      ? null
                      : (checked) {
                        unawaited(
                          change(
                            () => bridge.invoke('toggleGoal', {
                              'id': item['id'],
                              'done': checked == true,
                            }),
                          ),
                        );
                      },
            ),
            title: Text(_s(item, 'title')),
            onTap: () => goal(item),
            trailing: IconButton(
              tooltip: 'Delete goal',
              onPressed: () => remove('deleteGoal', item, 'goal'),
              icon: const Icon(Icons.delete_outline),
            ),
          ),
        ),
    ]);
  }

  Widget flashcards() {
    final cards = records('cards');
    final now = DateTime.now().millisecondsSinceEpoch;
    final due = cards.where((c) => _n(c, 'dueAt') <= now).toList();
    return _studyList([
      _Heading(
        'Spaced repetition',
        'Reveal the answer, then grade how easily you recalled it.',
        FilledButton.icon(
          onPressed: changing ? null : () => card(),
          icon: const Icon(Icons.add),
          label: const Text('Card'),
        ),
      ),
      Text(
        '${due.length} due · ${cards.length} total',
        style: Theme.of(context).textTheme.titleMedium,
      ),
      if (due.isEmpty)
        _Empty(
          cards.isEmpty
              ? 'Create your first flashcard to start practising.'
              : 'No card is due right now.',
        ),
      if (due.isNotEmpty)
        Builder(
          builder: (_) {
            final item = due.first, id = _n(due.first, 'id');
            return Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      _s(item, 'front'),
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                    const SizedBox(height: 9),
                    if (revealed == id) ...[
                      SelectableText(_s(item, 'back')),
                      const SizedBox(height: 12),
                      Wrap(
                        spacing: 7,
                        runSpacing: 5,
                        children: [
                          for (final rating in [
                            'Again',
                            'Hard',
                            'Good',
                            'Easy',
                          ])
                            OutlinedButton(
                              onPressed:
                                  changing
                                      ? null
                                      : () async {
                                        await change(
                                          () => bridge.invoke('reviewCard', {
                                            'id': id,
                                            'rating': rating.toLowerCase(),
                                          }),
                                        );
                                        if (mounted)
                                          setState(() => revealed = null);
                                      },
                              child: Text(rating),
                            ),
                        ],
                      ),
                    ] else
                      FilledButton.tonal(
                        onPressed: () => setState(() => revealed = id),
                        child: const Text('Reveal answer'),
                      ),
                  ],
                ),
              ),
            );
          },
        ),
      if (cards.isNotEmpty)
        Text('Your cards', style: Theme.of(context).textTheme.titleMedium),
      for (final item in cards)
        ListTile(
          title: Text(
            _s(item, 'front'),
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
          ),
          subtitle: Text(
            [
              if (bookTitle(item['documentId']) case final title?) title,
              if (_n(item, 'dueAt') <= now)
                'Due now'
              else
                'Next review: ${_time(_n(item, 'dueAt'))}',
            ].join(' · '),
          ),
          onTap: () => card(item),
          trailing: IconButton(
            tooltip: 'Delete flashcard',
            onPressed: () => remove('deleteCard', item, 'flashcard'),
            icon: const Icon(Icons.delete_outline),
          ),
        ),
    ]);
  }

  Widget focus() {
    final active = running;
    final target = active == null ? minutes * 60 : _n(active, 'targetSeconds');
    final elapsed =
        active == null
            ? 0
            : math.min(
              target,
              _n(active, 'elapsedSeconds') + clock.elapsed.inSeconds,
            );
    final remain = math.max(0, target - elapsed);
    return _studyList([
      const _Heading(
        'Focus timer',
        'Only time you explicitly save appears in your study insights. Closing this screen does not stop a running timer.',
      ),
      if (active == null) ...[
        Wrap(
          spacing: 7,
          children: [
            for (final x in [1, 15, 25, 45])
              ChoiceChip(
                label: Text('$x min'),
                selected: minutes == x,
                onSelected: (_) => setState(() => minutes = x),
              ),
          ],
        ),
        TextField(
          maxLength: 120,
          controller: focusLabel,
          decoration: const InputDecoration(
            labelText: 'What will you study? (optional)',
          ),
        ),
      ],
      Card(
        child: Padding(
          padding: const EdgeInsets.all(22),
          child: Column(
            children: [
              if (active != null) Text(_s(active, 'label')),
              Text(
                _duration(remain),
                style: Theme.of(context).textTheme.displayMedium,
              ),
              const SizedBox(height: 12),
              LinearProgressIndicator(
                value: target > 0 ? elapsed / target : 0.0,
              ),
              const SizedBox(height: 12),
              Text(
                active == null
                    ? 'Ready to start'
                    : remain == 0
                    ? 'Timer complete. Save the session below.'
                    : 'Focus in progress',
              ),
            ],
          ),
        ),
      ),
      if (active == null)
        FilledButton.icon(
          onPressed:
              changing
                  ? null
                  : () => change(
                    () => bridge.invoke('startTimer', {
                      'minutes': minutes,
                      'label': focusLabel.text,
                    }),
                  ),
          icon: const Icon(Icons.play_arrow),
          label: const Text('Start focus timer'),
        )
      else
        Wrap(
          spacing: 10,
          runSpacing: 8,
          children: [
            FilledButton(
              onPressed:
                  changing || elapsed == 0
                      ? null
                      : () => change(() => bridge.invoke('finishTimer')),
              child: const Text('Finish and save'),
            ),
            OutlinedButton(
              onPressed:
                  changing
                      ? null
                      : () async {
                        if (await _confirm(
                              context,
                              'Discard this session?',
                              'No time from this timer will be saved.',
                            ) &&
                            mounted) {
                          await change(() => bridge.invoke('discardTimer'));
                        }
                      },
              child: const Text('Discard'),
            ),
          ],
        ),
      const _Empty(
        'The timer uses elapsed device time when available. It does not detect whether you are actively reading.',
      ),
    ]);
  }

  Widget maps() {
    final list = records('maps');
    return _studyList([
      _Heading(
        'Mind maps',
        'Turn a topic into a connected map. Tap an idea to edit it or attach a branch.',
        FilledButton.icon(
          onPressed: changing ? null : newMap,
          icon: const Icon(Icons.add),
          label: const Text('Map'),
        ),
      ),
      if (list.isEmpty)
        const _Empty('Nothing mapped yet. Start with a central idea.'),
      for (final item in list)
        Card(
          child: ListTile(
            leading: const Icon(Icons.account_tree_outlined),
            title: Text(_s(item, 'title')),
            subtitle: Text('${_n(item, 'nodes')} ideas'),
            onTap: () async {
              await Navigator.of(context).push(
                MaterialPageRoute<void>(
                  builder:
                      (_) => _MindMap(
                        bridge: bridge,
                        id: _n(item, 'id'),
                        title: _s(item, 'title'),
                      ),
                ),
              );
              if (mounted) await reload();
            },
            trailing: IconButton(
              tooltip: 'Delete map',
              onPressed: () => remove('deleteMap', item, 'mind map'),
              icon: const Icon(Icons.delete_outline),
            ),
          ),
        ),
    ]);
  }

  Widget stats() {
    final days = records('days');
    final runs = records('recentRuns');
    final peak = days.fold<int>(0, (m, d) => math.max(m, _n(d, 'seconds')));
    final now = DateTime.now().millisecondsSinceEpoch;
    final cards = records('cards');
    final done = records('goals').where((e) => e['done'] == true).length;
    return _studyList([
      const _Heading(
        'Study insights',
        'A record of your saved focus sessions, completed goals, and actual flashcard reviews.',
      ),
      _Stat('Saved focus time', _timeSpan(_n(data ?? {}, 'totalSeconds'))),
      _Stat('Saved sessions', '${_n(data ?? {}, 'totalSessions')}'),
      _Stat('Completed goals', '$done / ${records('goals').length}'),
      _Stat(
        'Card reviews',
        '${cards.fold<int>(0, (n, r) => n + _n(r, 'reviews'))}',
      ),
      _Stat('Cards due', '${cards.where((r) => _n(r, 'dueAt') <= now).length}'),
      Text('Last seven days', style: Theme.of(context).textTheme.titleMedium),
      if (peak == 0)
        const _Empty('No saved focus time in the past seven days.'),
      for (final day in days)
        Row(
          children: [
            SizedBox(width: 98, child: Text(_s(day, 'day'))),
            Expanded(
              child: LinearProgressIndicator(
                value: peak > 0 ? _n(day, 'seconds') / peak : 0.0,
              ),
            ),
            const SizedBox(width: 8),
            SizedBox(
              width: 80,
              child: Text(
                _timeSpan(_n(day, 'seconds')),
                textAlign: TextAlign.end,
              ),
            ),
          ],
        ),
      if (runs.isNotEmpty)
        Text('Recent sessions', style: Theme.of(context).textTheme.titleMedium),
      for (final run in runs)
        ListTile(
          title: Text(_s(run, 'label')),
          subtitle: Text(_time(_n(run, 'startedAt'))),
          trailing: Text(_timeSpan(_n(run, 'seconds'))),
        ),
    ]);
  }
}

class _MindMap extends StatefulWidget {
  const _MindMap({required this.bridge, required this.id, required this.title});
  final StudyBridge bridge;
  final int id;
  final String title;
  @override
  State<_MindMap> createState() => _MindMapState();
}

class _MindMapState extends State<_MindMap> {
  List<StudyRecord>? rows;
  int? selected;
  String? error;
  bool busy = false;
  @override
  void initState() {
    super.initState();
    unawaited(load());
  }

  Future<void> load() async {
    try {
      final values = await widget.bridge.nodes(widget.id);
      if (!mounted) return;
      setState(() {
        rows = values;
        error = null;
        if (!values.any((v) => v['id'] == selected))
          selected = values.isEmpty ? null : _n(values.first, 'id');
      });
    } catch (e) {
      if (mounted) setState(() => error = _message(e));
    }
  }

  StudyRecord? get picked {
    for (final row in rows ?? <StudyRecord>[]) {
      if (row['id'] == selected) return row;
    }
    return null;
  }

  Future<void> editNode({required bool add}) async {
    final row = picked;
    if (row == null || busy) return;
    final input = await _ask(
      context,
      add ? 'Add connected idea' : 'Rename selected idea',
      [_Input('Idea', 120, initial: add ? '' : _s(row, 'label'), lines: 2)],
    );
    if (!mounted || input == null) return;
    setState(() => busy = true);
    try {
      if (add) {
        final id = await widget.bridge.invoke('addNode', {
          'id': widget.id,
          'parentId': row['id'],
          'label': input.values.first,
        });
        selected = (id as num).toInt();
      } else {
        await widget.bridge.invoke('editNode', {
          'id': row['id'],
          'label': input.values.first,
        });
      }
      await load();
    } catch (e) {
      if (mounted) _toast(context, _message(e));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> dropNode() async {
    final row = picked;
    if (row == null || row['parentId'] == null || busy) return;
    if (!await _confirm(
          context,
          'Delete this branch?',
          'Linked ideas under this branch will also be deleted.',
        ) ||
        !mounted)
      return;
    setState(() => busy = true);
    try {
      await widget.bridge.invoke('deleteNode', {'id': row['id']});
      selected = (row['parentId'] as num).toInt();
      await load();
    } catch (e) {
      if (mounted) _toast(context, _message(e));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final model = rows;
    final root = model == null || model.isEmpty ? null : model.first;
    final row = picked;
    return Scaffold(
      appBar: AppBar(
        title: Text(root == null ? widget.title : _s(root, 'label')),
      ),
      body:
          error != null
              ? Center(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(error!),
                    TextButton(onPressed: load, child: const Text('Retry')),
                  ],
                ),
              )
              : model == null
              ? const Center(child: CircularProgressIndicator())
              : Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.all(10),
                    child: Text(
                      row == null
                          ? 'No ideas'
                          : 'Selected: ${_s(row, 'label')} · Pinch to zoom or drag the map.',
                    ),
                  ),
                  Expanded(
                    child: _MindCanvas(
                      rows: model,
                      selected: selected,
                      onTap: (id) => setState(() => selected = id),
                    ),
                  ),
                  SafeArea(
                    top: false,
                    child: Padding(
                      padding: const EdgeInsets.all(10),
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 5,
                        children: [
                          FilledButton.icon(
                            onPressed:
                                row == null || busy
                                    ? null
                                    : () => editNode(add: true),
                            icon: const Icon(Icons.add),
                            label: const Text('Add branch'),
                          ),
                          OutlinedButton(
                            onPressed:
                                row == null || busy
                                    ? null
                                    : () => editNode(add: false),
                            child: const Text('Rename idea'),
                          ),
                          TextButton(
                            onPressed:
                                row == null || row['parentId'] == null || busy
                                    ? null
                                    : dropNode,
                            child: const Text('Delete branch'),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
    );
  }
}

class _MindCanvas extends StatelessWidget {
  const _MindCanvas({
    required this.rows,
    required this.selected,
    required this.onTap,
  });
  final List<StudyRecord> rows;
  final int? selected;
  final ValueChanged<int> onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final pos = <int, Offset>{};
    final counts = <int, int>{};
    final depths = <int, int>{};
    final edges = <(Offset, Offset)>[];
    var maxLength = 0;
    var maxDepth = 0;
    const width = 155.0, height = 53.0;
    for (final v in rows) {
      final id = _n(v, 'id'), parent = (v['parentId'] as num?)?.toInt();
      final depth = parent == null ? 0 : (depths[parent] ?? 0) + 1;
      final count = counts.update(depth, (n) => n + 1, ifAbsent: () => 0);
      maxLength = math.max(maxLength, count);
      maxDepth = math.max(maxDepth, depth);
      depths[id] = depth;
      final at = Offset(16 + depth * 196.0, 18 + count * 76.0);
      pos[id] = at;
      final source = pos[parent];
      if (source != null)
        edges.add((
          source + const Offset(width, height / 2),
          at + const Offset(0, height / 2),
        ));
    }
    return InteractiveViewer(
      constrained: false,
      boundaryMargin: const EdgeInsets.all(100),
      minScale: .28,
      maxScale: 2.5,
      child: SizedBox(
        width: math.max(340.0, maxDepth * 196 + width + 36),
        height: math.max(390.0, maxLength * 76 + height + 38),
        child: Stack(
          children: [
            Positioned.fill(
              child: CustomPaint(painter: _MapLines(edges, scheme.outline)),
            ),
            for (final row in rows)
              if (pos[_n(row, 'id')] case final at?)
                Positioned(
                  left: at.dx,
                  top: at.dy,
                  width: width,
                  height: height,
                  child: Tooltip(
                    message: _s(row, 'label'),
                    child:
                        selected == row['id']
                            ? FilledButton.tonal(
                              onPressed: () => onTap(_n(row, 'id')),
                              child: _mapText(row),
                            )
                            : OutlinedButton(
                              onPressed: () => onTap(_n(row, 'id')),
                              child: _mapText(row),
                            ),
                  ),
                ),
          ],
        ),
      ),
    );
  }

  Widget _mapText(StudyRecord row) => Text(
    _s(row, 'label'),
    maxLines: 2,
    overflow: TextOverflow.ellipsis,
    textAlign: TextAlign.center,
  );
}

class _MapLines extends CustomPainter {
  const _MapLines(this.edges, this.color);
  final List<(Offset, Offset)> edges;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    final pen =
        Paint()
          ..color = color
          ..strokeWidth = 2
          ..style = PaintingStyle.stroke;
    for (final (a, b) in edges) {
      final middle = (a.dx + b.dx) / 2;
      canvas.drawPath(
        Path()
          ..moveTo(a.dx, a.dy)
          ..cubicTo(middle, a.dy, middle, b.dy, b.dx, b.dy),
        pen,
      );
    }
  }

  @override
  bool shouldRepaint(covariant _MapLines oldDelegate) => true;
}

class _Input {
  const _Input(this.label, this.limit, {this.initial = '', this.lines = 1});
  final String label, initial;
  final int limit, lines;
}

class _Entry {
  const _Entry(this.values, this.document);
  final List<String> values;
  final String? document;
}

// A small dedicated form keeps responsive scrolling and controller lifetimes predictable.
Future<_Entry?> _ask(
  BuildContext context,
  String title,
  List<_Input> inputs, {
  List<LibraryBook> books = const [],
}) => showDialog<_Entry>(
  context: context,
  builder: (_) => _EntryDialog(title: title, inputs: inputs, books: books),
);

class _EntryDialog extends StatefulWidget {
  const _EntryDialog({
    required this.title,
    required this.inputs,
    required this.books,
  });
  final String title;
  final List<_Input> inputs;
  final List<LibraryBook> books;
  @override
  State<_EntryDialog> createState() => _EntryDialogState();
}

class _EntryDialogState extends State<_EntryDialog> {
  late final List<TextEditingController> fields =
      widget.inputs.map((i) => TextEditingController(text: i.initial)).toList();
  final form = GlobalKey<FormState>();
  String? book;
  @override
  void dispose() {
    for (final field in fields) {
      field.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: Text(widget.title),
    content: SizedBox(
      width: 460,
      child: SingleChildScrollView(
        child: Form(
          key: form,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              for (var i = 0; i < fields.length; i++)
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: TextFormField(
                    autofocus: i == 0,
                    controller: fields[i],
                    maxLength: widget.inputs[i].limit,
                    minLines: widget.inputs[i].lines >= 4 ? 3 : 1,
                    maxLines: widget.inputs[i].lines,
                    decoration: InputDecoration(
                      labelText: widget.inputs[i].label,
                      counterText: '',
                    ),
                    validator:
                        (v) =>
                            v == null || v.trim().isEmpty ? 'Required' : null,
                  ),
                ),
              if (widget.books.isNotEmpty)
                DropdownButton<String>(
                  isExpanded: true,
                  value: book ?? '',
                  onChanged: (selected) => setState(() => book = selected),
                  items: [
                    const DropdownMenuItem(
                      value: '',
                      child: Text('No linked document'),
                    ),
                    for (final row in widget.books.take(120))
                      DropdownMenuItem(
                        value: row.id,
                        child: Text(row.title, overflow: TextOverflow.ellipsis),
                      ),
                  ],
                ),
            ],
          ),
        ),
      ),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('Cancel'),
      ),
      FilledButton(
        onPressed: () {
          if (form.currentState?.validate() != true) return;
          Navigator.pop(
            context,
            _Entry(
              fields.map((f) => f.text.trim()).toList(),
              (book ?? '').isEmpty ? null : book,
            ),
          );
        },
        child: const Text('Save'),
      ),
    ],
  );
}

Future<bool> _confirm(BuildContext context, String title, String body) async =>
    await showDialog<bool>(
      context: context,
      builder:
          (context) => AlertDialog(
            title: Text(title),
            content: Text(body),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context, false),
                child: const Text('Cancel'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(context, true),
                child: const Text('Confirm'),
              ),
            ],
          ),
    ) ??
    false;

Widget _studyList(List<Widget> children) => ListView(
  padding: const EdgeInsets.fromLTRB(16, 16, 16, 32),
  children: [
    for (final widget in children)
      Padding(padding: const EdgeInsets.only(bottom: 8), child: widget),
  ],
);

class _Heading extends StatelessWidget {
  const _Heading(this.title, this.body, [this.button]);
  final String title, body;
  final Widget? button;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Row(
        children: [
          Expanded(
            child: Text(
              title,
              style: Theme.of(context).textTheme.headlineSmall,
            ),
          ),
          if (button case final action?) action,
        ],
      ),
      const SizedBox(height: 5),
      Text(body, style: Theme.of(context).textTheme.bodyMedium),
    ],
  );
}

class _Empty extends StatelessWidget {
  const _Empty(this.message);
  final String message;
  @override
  Widget build(BuildContext context) => Card(
    child: Padding(padding: const EdgeInsets.all(13), child: Text(message)),
  );
}

class _Stat extends StatelessWidget {
  const _Stat(this.label, this.value);
  final String label, value;
  @override
  Widget build(BuildContext context) => Card(
    child: ListTile(
      title: Text(label),
      trailing: Text(value, style: Theme.of(context).textTheme.titleMedium),
    ),
  );
}

int _n(StudyRecord value, String key) => (value[key] as num?)?.toInt() ?? 0;
String _s(StudyRecord value, String key) => value[key] as String? ?? '';
String _duration(int seconds) =>
    '${(seconds ~/ 60).toString().padLeft(2, '0')}:${(seconds % 60).toString().padLeft(2, '0')}';
String _timeSpan(int n) {
  if (n < 60) return '${n}s';
  if (n >= 3600) return '${n ~/ 3600}h ${n % 3600 ~/ 60}m';
  return '${n ~/ 60}m';
}

String _time(int at) {
  final d = DateTime.fromMillisecondsSinceEpoch(at);
  String p(int n) => n.toString().padLeft(2, '0');
  return '${d.year}-${p(d.month)}-${p(d.day)} ${p(d.hour)}:${p(d.minute)}';
}

void _toast(BuildContext context, String text) =>
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
String _message(Object e) =>
    e is PlatformException
        ? e.message ?? 'Study storage is unavailable.'
        : e is MissingPluginException
        ? 'Offline study tools need the ReadForge Android app.'
        : 'Could not load the local study tools.';
