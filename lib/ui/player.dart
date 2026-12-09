import 'dart:math' as math;
import 'package:flutter/material.dart';
import '../repository.dart';
import 'design.dart';

Future<void> toggleNarration(
  BuildContext context,
  NarrationController narration,
  LibraryBook book,
  int page,
  int sentence, {
  bool useExactPosition = false,
}) async {
  try {
    final changingDocument = narration.id != book.id;
    final changingPosition =
        !changingDocument &&
        (narration.page != page ||
            (useExactPosition && narration.sentence != sentence));
    if (changingDocument) {
      await narration.load(book, page: page, sentence: sentence);
      if (narration.id != book.id || narration.error != null) {
        if (context.mounted)
          say(
            context,
            narration.error ?? 'Could not open this document for narration.',
          );
        return;
      }
    } else if (changingPosition) {
      await narration.seek(page, sentence);
      if (narration.error != null) {
        if (context.mounted) say(context, narration.error!);
        return;
      }
    }
    if ((changingDocument || changingPosition) && narration.playing) return;
    if (narration.playing) {
      await narration.pause();
    } else {
      await narration.play();
    }
    if (narration.error != null && context.mounted)
      say(context, narration.error!);
  } catch (error) {
    if (context.mounted)
      say(
        context,
        safeFailure(error, 'Could not start the device reading voice.'),
      );
  }
}

Future<void> openPlayer(
  BuildContext context,
  LibraryBook book,
  NarrationController narration, {
  int? page,
  int? sentence,
}) async {
  await showModalBottomSheet<void>(
    context: context,
    showDragHandle: true,
    sheetAnimationStyle: quietSheet(context),
    useSafeArea: true,
    isScrollControlled: true,
    builder:
        (ctx) => _PlayerSheet(
          book: book,
          narration: narration,
          initialPage: page,
          initialSentence: sentence,
        ),
  );
}

class ReadForgeMiniPlayer extends StatelessWidget {
  const ReadForgeMiniPlayer({
    super.key,
    required this.book,
    required this.narration,
    required this.onExpand,
  });
  final LibraryBook book;
  final NarrationController narration;
  final VoidCallback onExpand;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: narration,
    builder: (context, _) {
      final c = Theme.of(context).colorScheme;
      final relevant = narration.id == book.id;
      final active = relevant && narration.playing;
      final page = relevant ? narration.page : book.page;
      final sentence = relevant ? narration.sentence : book.sentence;
      return Padding(
        padding: const EdgeInsets.fromLTRB(12, 5, 12, 6),
        child: Material(
          color: c.surfaceContainerHigh,
          borderRadius: BorderRadius.circular(18),
          child: Row(
            children: [
              Expanded(
                child: InkWell(
                  borderRadius: BorderRadius.circular(18),
                  onTap: onExpand,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 9,
                    ),
                    child: Row(
                      children: [
                        Icon(
                          active
                              ? Icons.graphic_eq_rounded
                              : Icons.headphones_rounded,
                          color: c.primary,
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                book.title,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: Theme.of(context).textTheme.titleSmall
                                    ?.copyWith(fontWeight: FontWeight.w700),
                              ),
                              Text(
                                '${active ? 'Reading aloud' : 'Audio reader'} • Page ${page + 1}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: Theme.of(context).textTheme.bodySmall
                                    ?.copyWith(color: c.onSurfaceVariant),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
              IconButton.filledTonal(
                tooltip: active ? 'Pause reading' : 'Read aloud',
                onPressed:
                    () => toggleNarration(
                      context,
                      narration,
                      book,
                      page,
                      sentence,
                    ),
                icon: Icon(
                  active ? Icons.pause_rounded : Icons.play_arrow_rounded,
                ),
              ),
              IconButton(
                tooltip: 'Expand audio player',
                onPressed: onExpand,
                icon: const Icon(Icons.open_in_full_rounded, size: 17),
              ),
              const SizedBox(width: 4),
            ],
          ),
        ),
      );
    },
  );
}

class _PlayerSheet extends StatelessWidget {
  const _PlayerSheet({
    required this.book,
    required this.narration,
    this.initialPage,
    this.initialSentence,
  });
  final int? initialPage, initialSentence;
  final LibraryBook book;
  final NarrationController narration;

  Future<void> _configureVoice(BuildContext context) async {
    List<Map<String, dynamic>> available;
    try {
      available = await narration.voices();
    } catch (_) {
      if (context.mounted)
        say(context, 'Could not read the installed device voice list.');
      return;
    }
    if (!context.mounted) return;
    final offline = available
        .where(
          (v) =>
              v['networkRequired'] != true &&
              v['requiresNetwork'] != true &&
              v['id'] is String,
        )
        .toList(growable: false);
    if (offline.isEmpty) {
      say(
        context,
        'No offline voices were listed. Install a voice pack in Android Text-to-speech settings.',
      );
      return;
    }
    final selected = await showDialog<String>(
      context: context,
      builder:
          (ctx) => AlertDialog(
            title: const Text('Installed voices'),
            content: SizedBox(
              width: 400,
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxHeight: 365),
                child: ListView(
                  shrinkWrap: true,
                  children:
                      offline
                          .map(
                            (v) => ListTile(
                              title: Text(
                                (v['name'] ?? v['id'])?.toString() ??
                                    'Device voice',
                              ),
                              subtitle:
                                  (v['locale'] ?? v['language'])?.toString() ==
                                          null
                                      ? null
                                      : Text(
                                        (v['locale'] ?? v['language'])
                                            .toString(),
                                      ),
                              onTap:
                                  () => Navigator.pop(ctx, v['id'] as String),
                            ),
                          )
                          .toList(),
                ),
              ),
            ),
          ),
    );
    if (selected != null && context.mounted) {
      try {
        await narration.setVoice(selected);
      } catch (_) {
        if (context.mounted) say(context, 'That voice could not be selected.');
      }
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: narration,
    builder: (context, _) {
      final theme = Theme.of(context);
      final activeBook = narration.id == book.id;
      final active = activeBook && narration.playing;
      final page = activeBook ? narration.page : (initialPage ?? book.page);
      final sentence =
          activeBook ? narration.sentence : (initialSentence ?? book.sentence);
      return SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(22, 0, 22, 25),
          child: ForgeWidth(
            max: 560,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const ForgeKicker('Offline audio reader'),
                const SizedBox(height: 15),
                BookGlyph(kind: book.kind, large: true),
                const SizedBox(height: 14),
                Text(
                  book.title,
                  maxLines: 3,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: theme.textTheme.headlineSmall?.copyWith(
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 5),
                Text(
                  'Page ${page + 1} of ${book.pageCount} • Sentence ${sentence + 1}',
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                ),
                const SizedBox(height: 16),
                _VoiceMeter(active: active),
                if (activeBook &&
                    narration.sentenceText?.isNotEmpty == true) ...[
                  const SizedBox(height: 8),
                  Text(
                    narration.sentenceText!,
                    maxLines: 3,
                    overflow: TextOverflow.ellipsis,
                    textAlign: TextAlign.center,
                    style: theme.textTheme.bodyMedium,
                  ),
                ],
                if (narration.error != null) ...[
                  const SizedBox(height: 10),
                  Text(
                    narration.error!,
                    textAlign: TextAlign.center,
                    style: TextStyle(color: theme.colorScheme.error),
                  ),
                ],
                const SizedBox(height: 9),
                Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    IconButton(
                      tooltip: 'Previous sentence',
                      onPressed: activeBook ? () => narration.previous() : null,
                      icon: const Icon(Icons.skip_previous_rounded),
                    ),
                    const SizedBox(width: 10),
                    FilledButton.tonalIcon(
                      onPressed:
                          () => toggleNarration(
                            context,
                            narration,
                            book,
                            page,
                            sentence,
                          ),
                      icon: Icon(
                        active ? Icons.pause_rounded : Icons.play_arrow_rounded,
                      ),
                      label: Text(active ? 'Pause' : 'Read aloud'),
                    ),
                    const SizedBox(width: 10),
                    IconButton(
                      tooltip: 'Next sentence',
                      onPressed: activeBook ? () => narration.next() : null,
                      icon: const Icon(Icons.skip_next_rounded),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Wrap(
                  spacing: 8,
                  runSpacing: 5,
                  alignment: WrapAlignment.center,
                  children: [
                    ActionChip(
                      avatar: const Icon(
                        Icons.record_voice_over_outlined,
                        size: 17,
                      ),
                      label: const Text('Device voice'),
                      onPressed: () => _configureVoice(context),
                    ),
                    PopupMenuButton<int>(
                      tooltip: 'Sleep timer',
                      onSelected: (n) async {
                        try {
                          await narration.setSleep(n);
                          if (context.mounted)
                            say(
                              context,
                              n == 0
                                  ? 'Sleep timer off.'
                                  : 'Playback will stop in $n minutes.',
                            );
                        } catch (_) {
                          if (context.mounted)
                            say(context, 'Could not set the sleep timer.');
                        }
                      },
                      itemBuilder:
                          (ctx) =>
                              [0, 10, 20, 30, 60]
                                  .map(
                                    (n) => PopupMenuItem(
                                      value: n,
                                      child: Text(
                                        n == 0
                                            ? 'Turn timer off'
                                            : '$n minutes',
                                      ),
                                    ),
                                  )
                                  .toList(),
                      child: const Chip(
                        avatar: Icon(Icons.bedtime_outlined, size: 17),
                        label: Text('Sleep timer'),
                      ),
                    ),
                    ActionChip(
                      avatar: const Icon(Icons.stop_rounded, size: 17),
                      label: const Text('Stop'),
                      onPressed: activeBook ? () => narration.stop() : null,
                    ),
                  ],
                ),
                const SizedBox(height: 9),
                ForgeCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _Tunable(
                        title: 'Speed',
                        value: narration.speed,
                        min: .5,
                        max: 3,
                        divisions: 10,
                        suffix: '×',
                        save: narration.setSpeed,
                      ),
                      _Tunable(
                        title: 'Pitch',
                        value: narration.pitch,
                        min: .5,
                        max: 2,
                        divisions: 15,
                        suffix: '×',
                        save: narration.setPitch,
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    },
  );
}

class _Tunable extends StatefulWidget {
  const _Tunable({
    required this.title,
    required this.value,
    required this.min,
    required this.max,
    required this.divisions,
    required this.suffix,
    required this.save,
  });
  final String title, suffix;
  final double value, min, max;
  final int divisions;
  final Future<void> Function(double) save;

  @override
  State<_Tunable> createState() => _TunableState();
}

class _TunableState extends State<_Tunable> {
  double? _preview;
  @override
  Widget build(BuildContext context) {
    final v =
        (_preview ?? widget.value).clamp(widget.min, widget.max).toDouble();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '${widget.title}  ${v.toStringAsFixed(2)}${widget.suffix}',
          style: Theme.of(context).textTheme.titleSmall,
        ),
        Slider(
          value: v,
          min: widget.min,
          max: widget.max,
          divisions: widget.divisions,
          semanticFormatterCallback:
              (value) => '${widget.title} ${value.toStringAsFixed(2)} times',
          onChanged: (value) => setState(() => _preview = value),
          onChangeEnd: (value) async {
            try {
              await widget.save(value);
            } catch (_) {
              if (context.mounted)
                say(context, 'Could not update ${widget.title.toLowerCase()}.');
            }
            if (mounted) setState(() => _preview = null);
          },
        ),
      ],
    );
  }
}

class _VoiceMeter extends StatefulWidget {
  const _VoiceMeter({required this.active});
  final bool active;
  @override
  State<_VoiceMeter> createState() => _VoiceMeterState();
}

class _VoiceMeterState extends State<_VoiceMeter>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  late final AnimationController _turn = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1050),
  );
  bool _systemReduced = false;
  bool _foreground = true;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _foreground =
        WidgetsBinding.instance.lifecycleState == null ||
        WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _systemReduced = MediaQuery.of(context).disableAnimations;
    _sync();
  }

  @override
  void didUpdateWidget(covariant _VoiceMeter oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.active != widget.active) _sync();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _foreground = state == AppLifecycleState.resumed;
    _sync();
  }

  void _sync() {
    final animate = widget.active && !_systemReduced && _foreground;
    if (animate && !_turn.isAnimating) _turn.repeat();
    if (!animate && _turn.isAnimating) _turn.stop();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _turn.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Semantics(
    label: widget.active ? 'Playback is active' : 'Playback is paused',
    child: SizedBox(
      height: 32,
      child: AnimatedBuilder(
        animation: _turn,
        builder:
            (context, _) => Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                for (var i = 0; i < 17; i++)
                  Container(
                    width: 4,
                    margin: const EdgeInsets.symmetric(horizontal: 2),
                    height:
                        widget.active && !_systemReduced
                            ? 6 +
                                22 *
                                    (.5 +
                                            .5 *
                                                math.sin(
                                                  _turn.value * math.pi * 2 +
                                                      i * .67,
                                                ))
                                        .abs()
                            : 4 + (i % 5).toDouble() * 1.5,
                    decoration: BoxDecoration(
                      color:
                          i % 3 == 0
                              ? forgeTeal
                              : Theme.of(context).colorScheme.primary,
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
              ],
            ),
      ),
    ),
  );
}
