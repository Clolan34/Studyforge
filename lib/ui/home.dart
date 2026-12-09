import 'package:flutter/material.dart';
import '../edition.dart';
import '../repository.dart';
import 'design.dart';
import 'player.dart';
import 'reader.dart';

enum _Sort { recent, name, largest, progress }

const _importFormats =
    readForgeEdition < 2
        ? 'Choose a text-based PDF, TXT or DRM-free EPUB from Android storage.'
        : 'Choose a text-based PDF, TXT, DRM-free EPUB, DOCX, PPTX, JPEG, PNG or WebP. Image text is extracted on this device.';

class ReadForgeHome extends StatefulWidget {
  const ReadForgeHome({
    super.key,
    required this.repository,
    required this.narration,
    required this.onSettings,
    this.onStudy,
  });
  final ReadingRepository repository;
  final NarrationController narration;
  final VoidCallback onSettings;
  final VoidCallback? onStudy;

  @override
  State<ReadForgeHome> createState() => _ReadForgeHomeState();
}

class _ReadForgeHomeState extends State<ReadForgeHome> {
  late Future<List<LibraryBook>> _load;
  Future<List<(LibraryBook, ReaderMark)>>? _notebook;
  Future<List<Map<String, dynamic>>>? _folders;
  final _query = TextEditingController();
  int _view = 0;
  bool _busy = false, _favorites = false;
  _Sort _sort = _Sort.recent;
  int? _folder;

  ReadingRepository get repo => widget.repository;

  @override
  void initState() {
    super.initState();
    _load = repo.list();
  }

  @override
  void dispose() {
    _query.dispose();
    super.dispose();
  }

  void _refresh() => setState(() {
    _load = repo.list();
    _folders = null;
    _notebook = null;
  });

  Future<void> _import() async {
    if (_busy) return;
    setState(() => _busy = true);
    LibraryBook? imported;
    try {
      imported = await repo.importBook();
    } catch (error) {
      if (mounted)
        say(
          context,
          safeFailure(
            error,
            'Could not import this file. Check that your Android storage provider can open it.',
          ),
        );
    } finally {
      if (mounted) setState(() => _busy = false);
    }
    if (!mounted || imported == null) return;
    _refresh();
    await _open(imported);
  }

  Future<void> _open(LibraryBook book, [int? page, int? sentence]) async {
    final n = widget.narration;
    final here = page ?? (n.id == book.id ? n.page : book.page);
    final word =
        sentence ??
        (page == null && n.id == book.id ? n.sentence : book.sentence);
    await Navigator.of(context).push<void>(
      PageRouteBuilder<void>(
        transitionDuration: quietMotion(context, 230),
        reverseTransitionDuration: quietMotion(context, 190),
        transitionsBuilder:
            (context, animation, _, child) =>
                FadeTransition(opacity: animation, child: child),
        pageBuilder:
            (context, _, _) => ReadForgeReader(
              repository: repo,
              narration: n,
              book: book,
              initialPage: here,
              initialSentence: word,
            ),
      ),
    );
    if (mounted) _refresh();
  }

  Future<void> _update(LibraryBook b, String action) async {
    try {
      if (action == 'folder') {
        final options = await repo.folders();
        if (!mounted) return;
        final folder = await showDialog<int>(
          context: context,
          builder:
              (ctx) => AlertDialog(
                title: const Text('Move to folder'),
                content: SizedBox(
                  width: 370,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxHeight: 345),
                    child: ListView(
                      shrinkWrap: true,
                      children: [
                        ListTile(
                          leading: const Icon(Icons.inbox_outlined),
                          title: const Text('No folder'),
                          onTap: () => Navigator.pop(ctx, -1),
                        ),
                        for (final f in options)
                          if (f['id'] is num)
                            ListTile(
                              leading: const Icon(Icons.folder_outlined),
                              title: Text(f['name']?.toString() ?? 'Folder'),
                              onTap:
                                  () => Navigator.pop(
                                    ctx,
                                    (f['id'] as num).toInt(),
                                  ),
                            ),
                      ],
                    ),
                  ),
                ),
              ),
        );
        if (!mounted || folder == null) return;
        await repo.moveToFolder(b.id, folder == -1 ? null : folder);
      } else if (action == 'favorite') {
        await repo.setFavorite(b.id, !b.favorite);
      } else if (action == 'rename') {
        var draft = b.title;
        final newTitle = await showDialog<String>(
          context: context,
          builder:
              (ctx) => AlertDialog(
                title: const Text('Rename document'),
                content: TextFormField(
                  initialValue: draft,
                  autofocus: true,
                  maxLength: 120,
                  decoration: const InputDecoration(labelText: 'Title'),
                  onChanged: (v) => draft = v,
                  onFieldSubmitted: (v) => Navigator.pop(ctx, v),
                ),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(ctx),
                    child: const Text('Cancel'),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.pop(ctx, draft),
                    child: const Text('Save'),
                  ),
                ],
              ),
        );
        if (!mounted || newTitle?.trim().isNotEmpty != true) return;
        await repo.rename(b.id, newTitle!.trim());
      } else if (action == 'delete') {
        final confirmed = await showDialog<bool>(
          context: context,
          builder:
              (ctx) => AlertDialog(
                title: const Text('Remove from this library?'),
                content: Text(
                  '“${b.title}” and its local reading progress and notes will be removed. The source file outside ReadForge isn’t changed.',
                ),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(ctx, false),
                    child: const Text('Cancel'),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.pop(ctx, true),
                    child: const Text('Remove'),
                  ),
                ],
              ),
        );
        if (!mounted || confirmed != true) return;
        if (widget.narration.id == b.id) await widget.narration.stop();
        await repo.delete(b.id);
      }
      if (mounted) _refresh();
    } catch (error) {
      if (mounted)
        say(
          context,
          safeFailure(error, 'The library could not save that change.'),
        );
    }
  }

  Future<void> _newFolder() async {
    var draft = '';
    final name = await showDialog<String>(
      context: context,
      builder:
          (ctx) => AlertDialog(
            title: const Text('New folder'),
            content: TextFormField(
              autofocus: true,
              maxLength: 75,
              onChanged: (v) => draft = v,
              decoration: const InputDecoration(
                labelText: 'Course, semester or subject',
              ),
              onFieldSubmitted: (v) => Navigator.pop(ctx, v.trim()),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx),
                child: const Text('Cancel'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(ctx, draft.trim()),
                child: const Text('Create folder'),
              ),
            ],
          ),
    );
    if (!mounted || name == null || name.isEmpty) return;
    try {
      final folder = await repo.createFolder(name);
      if (mounted) {
        _folder = folder;
        _refresh();
      }
    } catch (_) {
      if (mounted) say(context, 'Could not create that folder.');
    }
  }

  Future<List<(LibraryBook, ReaderMark)>> _readNotebook(
    List<LibraryBook> books,
  ) async {
    final pairs = <(LibraryBook, ReaderMark)>[];
    for (final book in books) {
      final marks = await repo.marks(book.id);
      for (final m in marks.reversed) {
        pairs.add((book, m));
      }
    }
    return pairs;
  }

  double _progress(LibraryBook b) {
    final n = widget.narration;
    return readingProgress(n.id == b.id ? n.page : b.page, b.pageCount);
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return FutureBuilder<List<LibraryBook>>(
      future: _load,
      builder: (context, snap) {
        final books = snap.data ?? const <LibraryBook>[];
        return Scaffold(
          appBar: AppBar(
            centerTitle: false,
            title: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Container(
                  width: 34,
                  height: 34,
                  decoration: BoxDecoration(
                    gradient: const LinearGradient(
                      colors: [forgePurple, Color(0xff4949bc)],
                    ),
                    borderRadius: BorderRadius.circular(11),
                  ),
                  child: const Icon(
                    Icons.auto_stories_rounded,
                    size: 18,
                    color: Colors.white,
                  ),
                ),
                const SizedBox(width: 9),
                Flexible(
                  child: Text(
                    'ReadForge AI',
                    overflow: TextOverflow.ellipsis,
                    style: t.textTheme.titleLarge?.copyWith(
                      fontWeight: FontWeight.w800,
                      letterSpacing: -.45,
                    ),
                  ),
                ),
              ],
            ),
            actions: [
              if (widget.onStudy != null)
                IconButton(
                  onPressed: widget.onStudy,
                  tooltip: 'Learning tools',
                  icon: const Icon(Icons.school_outlined),
                ),
              IconButton(
                onPressed: widget.onSettings,
                tooltip: 'Settings',
                icon: const Icon(Icons.tune_rounded),
              ),
              const SizedBox(width: 4),
            ],
          ),
          body: SafeArea(
            top: false,
            bottom: false,
            child: ForgeWidth(
              child:
                  _busy
                      ? const ListViewForLoading(label: 'Importing document…')
                      : snap.connectionState == ConnectionState.waiting &&
                          !snap.hasData
                      ? const ListViewForLoading(
                        label: 'Opening your local library…',
                      )
                      : snap.hasError
                      ? ListView(
                        padding: const EdgeInsets.all(18),
                        children: [
                          ForgeBlank(
                            icon: Icons.folder_off_outlined,
                            title: 'Library unavailable',
                            body:
                                'ReadForge couldn’t open the local library. Try again to reload it.',
                            label: 'Retry',
                            onAction: _refresh,
                          ),
                        ],
                      )
                      : switch (_view) {
                        0 => _home(books),
                        1 => _library(books),
                        _ => _notes(books),
                      },
            ),
          ),
          bottomNavigationBar: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              ListenableBuilder(
                listenable: widget.narration,
                builder: (context, _) {
                  final id = widget.narration.id;
                  if (id == null) return const SizedBox.shrink();
                  final b = books.where((d) => d.id == id).firstOrNull;
                  if (b == null) return const SizedBox.shrink();
                  return ForgeWidth(
                    child: ReadForgeMiniPlayer(
                      book: b,
                      narration: widget.narration,
                      onExpand: () => openPlayer(context, b, widget.narration),
                    ),
                  );
                },
              ),
              NavigationBar(
                selectedIndex: _view,
                onDestinationSelected: (i) => setState(() => _view = i),
                destinations: const [
                  NavigationDestination(
                    icon: Icon(Icons.space_dashboard_outlined),
                    selectedIcon: Icon(Icons.space_dashboard_rounded),
                    label: 'Home',
                  ),
                  NavigationDestination(
                    icon: Icon(Icons.local_library_outlined),
                    selectedIcon: Icon(Icons.local_library_rounded),
                    label: 'Library',
                  ),
                  NavigationDestination(
                    icon: Icon(Icons.bookmarks_outlined),
                    selectedIcon: Icon(Icons.bookmarks_rounded),
                    label: 'Notebook',
                  ),
                ],
              ),
            ],
          ),
        );
      },
    );
  }

  Widget _home(List<LibraryBook> books) {
    final t = Theme.of(context);
    final sorted = [...books]
      ..sort((a, b) => b.updatedAt.compareTo(a.updatedAt));
    final resume = sorted.firstOrNull;
    return ListView(
      key: const PageStorageKey('forge-home'),
      padding: const EdgeInsets.fromLTRB(16, 7, 16, 24),
      children: [
        Container(
          clipBehavior: Clip.antiAlias,
          decoration: BoxDecoration(
            gradient: const LinearGradient(
              colors: [Color(0xff101e3d), Color(0xff322359), Color(0xff142948)],
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
            ),
            borderRadius: BorderRadius.circular(28),
            border: Border.all(color: const Color(0xff626288)),
          ),
          child: Stack(
            children: [
              const Positioned(
                top: -49,
                right: -44,
                child: _Halo(size: 184, color: Color(0xff657afa)),
              ),
              const Positioned(
                bottom: -62,
                left: -43,
                child: _Halo(size: 151, color: Color(0xff24d0b2)),
              ),
              Padding(
                padding: const EdgeInsets.all(23),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const ForgeKicker(
                      'Your private reading space',
                      color: Color(0xff6ceada),
                    ),
                    const SizedBox(height: 12),
                    Text(
                      'Listen. Understand.\nMaster.',
                      style: t.textTheme.headlineMedium?.copyWith(
                        color: Colors.white,
                        height: 1.16,
                        fontWeight: FontWeight.w800,
                        letterSpacing: -.95,
                      ),
                    ),
                    const SizedBox(height: 10),
                    const Text(
                      'Turn your books and lecture notes into a reading and listening library, right on your device.',
                      style: TextStyle(color: Color(0xffd7def2), height: 1.55),
                    ),
                    const SizedBox(height: 17),
                    Wrap(
                      spacing: 10,
                      runSpacing: 9,
                      children: [
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: const Color(0xff70efdb),
                            foregroundColor: forgeNavy,
                          ),
                          onPressed: _busy ? null : _import,
                          icon: const Icon(Icons.add_rounded),
                          label: const Text('Import document'),
                        ),
                        OutlinedButton(
                          onPressed: () => setState(() => _view = 1),
                          style: OutlinedButton.styleFrom(
                            foregroundColor: Colors.white,
                            side: const BorderSide(color: Color(0xff96a4cc)),
                          ),
                          child: const Text('Open library'),
                        ),
                        if (widget.onStudy != null)
                          OutlinedButton(
                            onPressed: widget.onStudy,
                            style: OutlinedButton.styleFrom(
                              foregroundColor: Colors.white,
                              side: const BorderSide(color: Color(0xff96a4cc)),
                            ),
                            child: const Text('Learning tools'),
                          ),
                      ],
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 20),
        if (resume != null) ...[
          const ForgeKicker('Continue independently'),
          const SizedBox(height: 9),
          _BookRow(
            book: resume,
            progress: _progress(resume),
            onOpen: () => _open(resume),
            onAction: (action) => _update(resume, action),
          ),
          const SizedBox(height: 19),
        ],
        Text(
          books.isEmpty
              ? 'Start with a real document'
              : 'Your recent documents',
          style: t.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 9),
        if (books.isEmpty)
          const ForgeCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                _StepFeature(
                  icon: Icons.upload_file_rounded,
                  title: '1. Import a file',
                  caption: _importFormats,
                ),
                SizedBox(height: 14),
                _StepFeature(
                  icon: Icons.headphones_outlined,
                  title: '2. Read or listen',
                  caption:
                      'Use an installed Android voice. No account or cloud service is needed for the reader.',
                ),
                SizedBox(height: 14),
                _StepFeature(
                  icon: Icons.bookmark_add_outlined,
                  title: '3. Keep your place',
                  caption:
                      'Save bookmarks and notes and return to the page later.',
                ),
              ],
            ),
          )
        else
          for (final book in sorted.take(4)) ...[
            _BookRow(
              book: book,
              progress: _progress(book),
              onOpen: () => _open(book),
              onAction: (action) => _update(book, action),
            ),
            const SizedBox(height: 8),
          ],
      ],
    );
  }

  Widget _library(List<LibraryBook> books) {
    final t = Theme.of(context);
    final search = _query.text.trim().toLowerCase();
    final visible =
        books.where((b) {
          if (_favorites && !b.favorite) return false;
          if (_folder != null &&
              (_folder == -1 ? b.folderId != null : b.folderId != _folder))
            return false;
          return search.isEmpty ||
              '${b.title} ${b.filename} ${b.kind}'.toLowerCase().contains(
                search,
              );
        }).toList();
    visible.sort(
      (a, b) => switch (_sort) {
        _Sort.recent => b.updatedAt.compareTo(a.updatedAt),
        _Sort.name => a.title.toLowerCase().compareTo(b.title.toLowerCase()),
        _Sort.largest => b.size.compareTo(a.size),
        _Sort.progress => _progress(b).compareTo(_progress(a)),
      },
    );

    return ListView.builder(
      key: const PageStorageKey('forge-library'),
      padding: const EdgeInsets.fromLTRB(16, 7, 16, 24),
      itemCount: (visible.isEmpty ? 1 : visible.length) + 1,
      itemBuilder: (context, index) {
        if (index == 0)
          return Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const ForgeKicker('Local · no account'),
              const SizedBox(height: 5),
              Text(
                'Digital library',
                style: t.textTheme.headlineMedium?.copyWith(
                  fontWeight: FontWeight.w800,
                ),
              ),
              const SizedBox(height: 9),
              Text(
                '${books.length} documents • ${fileSize(books.fold<int>(0, (sum, b) => sum + b.size))} of original files',
                style: t.textTheme.bodySmall?.copyWith(
                  color: t.colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: 14),
              TextField(
                controller: _query,
                textInputAction: TextInputAction.search,
                onChanged: (_) => setState(() {}),
                decoration: InputDecoration(
                  labelText: 'Search library',
                  prefixIcon: const Icon(Icons.search_rounded),
                  suffixIcon:
                      _query.text.isEmpty
                          ? null
                          : IconButton(
                            tooltip: 'Clear search',
                            onPressed: () => setState(_query.clear),
                            icon: const Icon(Icons.close_rounded),
                          ),
                  border: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(17),
                  ),
                ),
              ),
              const SizedBox(height: 8),
              FutureBuilder<List<Map<String, dynamic>>>(
                future: _folders ??= repo.folders(),
                builder: (context, state) {
                  final folders = state.data ?? const <Map<String, dynamic>>[];
                  final selected =
                      folders.where((f) => f['id'] == _folder).firstOrNull;
                  return Wrap(
                    spacing: 7,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      PopupMenuButton<int>(
                        tooltip: 'Filter by folder',
                        onSelected:
                            (i) => setState(() => _folder = i == -2 ? null : i),
                        itemBuilder:
                            (ctx) => [
                              const PopupMenuItem(
                                value: -2,
                                child: Text('All folders'),
                              ),
                              const PopupMenuItem(
                                value: -1,
                                child: Text('No folder'),
                              ),
                              for (final f in folders)
                                if (f['id'] is num)
                                  PopupMenuItem(
                                    value: (f['id'] as num).toInt(),
                                    child: Text(
                                      f['name']?.toString() ?? 'Folder',
                                    ),
                                  ),
                            ],
                        child: Chip(
                          avatar: const Icon(Icons.folder_outlined, size: 17),
                          label: Text(
                            _folder == -1
                                ? 'No folder'
                                : selected?['name']?.toString() ??
                                    'All folders',
                          ),
                        ),
                      ),
                      TextButton.icon(
                        onPressed: _newFolder,
                        icon: const Icon(Icons.create_new_folder_outlined),
                        label: const Text('New folder'),
                      ),
                    ],
                  );
                },
              ),
              Wrap(
                spacing: 7,
                runSpacing: 2,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  FilterChip(
                    selected: _favorites,
                    onSelected: (value) => setState(() => _favorites = value),
                    label: const Text('Favorites'),
                    avatar: const Icon(Icons.favorite_border, size: 16),
                  ),
                  PopupMenuButton<_Sort>(
                    tooltip: 'Sort library',
                    initialValue: _sort,
                    onSelected: (value) => setState(() => _sort = value),
                    itemBuilder:
                        (_) => const [
                          PopupMenuItem(
                            value: _Sort.recent,
                            child: Text('Most recent'),
                          ),
                          PopupMenuItem(
                            value: _Sort.name,
                            child: Text('Title A–Z'),
                          ),
                          PopupMenuItem(
                            value: _Sort.largest,
                            child: Text('Largest file'),
                          ),
                          PopupMenuItem(
                            value: _Sort.progress,
                            child: Text('Page progress'),
                          ),
                        ],
                    child: const Chip(
                      avatar: Icon(Icons.sort_outlined, size: 17),
                      label: Text('Sort'),
                    ),
                  ),
                  TextButton.icon(
                    onPressed: _import,
                    icon: const Icon(Icons.add_rounded),
                    label: const Text('Import document'),
                  ),
                ],
              ),
              const SizedBox(height: 13),
            ],
          );
        if (visible.isEmpty)
          return ForgeBlank(
            icon:
                books.isEmpty
                    ? Icons.local_library_outlined
                    : Icons.search_off_rounded,
            title: books.isEmpty ? 'No documents yet' : 'Nothing matches',
            body:
                books.isEmpty
                    ? _importFormats
                    : 'Change your search or reset your folder and Favorites filters.',
            label: books.isEmpty ? 'Import a document' : null,
            onAction: books.isEmpty ? _import : null,
          );
        final b = visible[index - 1];
        return Padding(
          padding: const EdgeInsets.only(bottom: 8),
          child: _BookRow(
            book: b,
            progress: _progress(b),
            onOpen: () => _open(b),
            onAction: (action) => _update(b, action),
          ),
        );
      },
    );
  }

  Widget _notes(List<LibraryBook> books) {
    _notebook ??= _readNotebook(books);
    return FutureBuilder<List<(LibraryBook, ReaderMark)>>(
      future: _notebook,
      builder: (context, snap) {
        final items = snap.data ?? const <(LibraryBook, ReaderMark)>[];
        final t = Theme.of(context);
        return ListView.builder(
          key: const PageStorageKey('forge-notebook'),
          padding: const EdgeInsets.fromLTRB(16, 7, 16, 24),
          itemCount: (items.isEmpty ? 1 : items.length) + 1,
          itemBuilder: (context, index) {
            if (index == 0)
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const ForgeKicker('Saved on this device'),
                  const SizedBox(height: 5),
                  Text(
                    'Personal notebook',
                    style: t.textTheme.headlineMedium?.copyWith(
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Bookmarks and notes from across your library.',
                    style: t.textTheme.bodyMedium,
                  ),
                  const SizedBox(height: 14),
                ],
              );
            if (snap.connectionState == ConnectionState.waiting)
              return const ForgeLoading('Opening your notes…');
            if (snap.hasError)
              return ForgeBlank(
                icon: Icons.error_outline,
                title: 'Could not read notes',
                body: 'Try reloading the local library.',
                onAction: _refresh,
                label: 'Retry',
              );
            if (items.isEmpty)
              return const ForgeBlank(
                icon: Icons.bookmark_add_outlined,
                title: 'Nothing saved yet',
                body:
                    'Open a document and add a bookmark or a note to see it here.',
              );
            final (book, mark) = items[index - 1];
            return Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: ForgeCard(
                padding: const EdgeInsets.all(3),
                child: ListTile(
                  leading: Icon(
                    mark.note.trim().isEmpty
                        ? Icons.bookmark_rounded
                        : Icons.sticky_note_2_outlined,
                  ),
                  title: Text(
                    mark.note.trim().isEmpty ? 'Bookmark' : mark.note.trim(),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  subtitle: Text(
                    '${book.title} • Page ${mark.page + 1}',
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () => _open(book, mark.page, mark.sentence),
                ),
              ),
            );
          },
        );
      },
    );
  }
}

class ListViewForLoading extends StatelessWidget {
  const ListViewForLoading({super.key, required this.label});
  final String label;
  @override
  Widget build(BuildContext context) => ListView(
    padding: const EdgeInsets.all(17),
    children: [ForgeLoading(label)],
  );
}

class _Halo extends StatelessWidget {
  const _Halo({required this.size, required this.color});
  final double size;
  final Color color;
  @override
  Widget build(BuildContext context) => IgnorePointer(
    child: Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        gradient: RadialGradient(
          colors: [color.withValues(alpha: .3), color.withValues(alpha: 0)],
        ),
      ),
    ),
  );
}

class _StepFeature extends StatelessWidget {
  const _StepFeature({
    required this.icon,
    required this.title,
    required this.caption,
  });
  final IconData icon;
  final String title, caption;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(icon, size: 23, color: t.colorScheme.primary),
        const SizedBox(width: 13),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                title,
                style: t.textTheme.titleSmall?.copyWith(
                  fontWeight: FontWeight.w800,
                ),
              ),
              Text(
                caption,
                style: t.textTheme.bodySmall?.copyWith(
                  color: t.colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _BookRow extends StatelessWidget {
  const _BookRow({
    required this.book,
    required this.progress,
    required this.onOpen,
    required this.onAction,
  });
  final LibraryBook book;
  final double progress;
  final VoidCallback onOpen;
  final ValueChanged<String> onAction;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return ForgeCard(
      padding: EdgeInsets.zero,
      child: Material(
        color: Colors.transparent,
        borderRadius: BorderRadius.circular(23),
        child: Row(
          children: [
            Expanded(
              child: InkWell(
                onTap: onOpen,
                borderRadius: BorderRadius.circular(23),
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(11, 9, 7, 9),
                  child: Row(
                    children: [
                      BookGlyph(kind: book.kind),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              book.title,
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: t.textTheme.titleSmall?.copyWith(
                                fontWeight: FontWeight.w800,
                              ),
                            ),
                            const SizedBox(height: 3),
                            Text(
                              '${book.kind.toUpperCase()} • ${book.pageCount} pages • ${fileSize(book.size)}${book.folderName == null ? '' : ' • ${book.folderName}'}',
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: t.textTheme.bodySmall?.copyWith(
                                color: t.colorScheme.onSurfaceVariant,
                              ),
                            ),
                            const SizedBox(height: 8),
                            ClipRRect(
                              borderRadius: BorderRadius.circular(8),
                              child: LinearProgressIndicator(
                                value: progress,
                                minHeight: 4,
                                semanticsLabel: 'Position in document',
                                semanticsValue:
                                    '${(progress * 100).round()} percent of pages reached',
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
            PopupMenuButton<String>(
              tooltip: 'Document options',
              onSelected: onAction,
              itemBuilder:
                  (_) => [
                    PopupMenuItem(
                      value: 'favorite',
                      child: Text(
                        book.favorite ? 'Remove favorite' : 'Add favorite',
                      ),
                    ),
                    const PopupMenuItem(value: 'rename', child: Text('Rename')),
                    const PopupMenuItem(
                      value: 'folder',
                      child: Text('Move to folder'),
                    ),
                    const PopupMenuItem(
                      value: 'delete',
                      child: Text('Remove from library'),
                    ),
                  ],
              icon: Icon(
                book.favorite
                    ? Icons.favorite_rounded
                    : Icons.more_vert_rounded,
                color: book.favorite ? t.colorScheme.primary : null,
                size: 20,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
