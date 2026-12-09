import 'package:flutter/material.dart';
import 'repository.dart';
import 'edition.dart';
import 'learning_centre.dart';
import 'ui/readforge_ui.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const ReadForgeApp());
}

class ReadForgeApp extends StatefulWidget {
  const ReadForgeApp({
    super.key,
    this.repository = const ReadingRepository(),
    this.narration,
  });
  final ReadingRepository repository;
  final NarrationController? narration;
  @override
  State<ReadForgeApp> createState() => _ReadForgeAppState();
}

class _ReadForgeAppState extends State<ReadForgeApp> {
  late final NarrationController _narration =
      widget.narration ?? NarrationController();
  ThemeMode _theme = ThemeMode.system;
  bool _reduceMotion = false, _onboarded = false, _ready = false;

  @override
  void initState() {
    super.initState();
    _restore();
  }

  Future<void> _restore() async {
    Map<String, dynamic> values = {};
    try {
      values = await widget.repository.preferences();
    } catch (_) {}
    if (!mounted) return;
    setState(() {
      _theme = ThemeMode.values.firstWhere(
        (v) => v.name == values['theme'],
        orElse: () => ThemeMode.system,
      );
      _reduceMotion = values['reduceMotion'] == true;
      _onboarded = values['onboarded'] == true;
      _ready = true;
    });
  }

  void _save() async {
    try {
      await widget.repository.savePreferences(
        _theme.name,
        _reduceMotion,
        _onboarded,
      );
    } catch (_) {
      /* The session remains usable when preferences cannot be written. */
    }
  }

  @override
  void dispose() {
    if (widget.narration == null) _narration.dispose();
    super.dispose();
  }

  ThemeData _visual(Brightness brightness) {
    final dark = brightness == Brightness.dark;
    final colors = ColorScheme.fromSeed(
      seedColor: const Color(0xFF7137C8),
      brightness: brightness,
      primary: dark ? const Color(0xFFCFB7FF) : const Color(0xFF6031AA),
      secondary: dark ? const Color(0xFF4ADECF) : const Color(0xFF006C64),
      tertiary: dark ? const Color(0xFF82D8FF) : const Color(0xFF006489),
      surface: dark ? const Color(0xFF0B1931) : const Color(0xFFF7F9FC),
      onSurface: dark ? const Color(0xFFF2F6FF) : const Color(0xFF101D36),
    );
    return ThemeData(
      useMaterial3: true,
      colorScheme: colors,
      scaffoldBackgroundColor: colors.surface,
      splashFactory: InkRipple.splashFactory,
      appBarTheme: AppBarTheme(
        backgroundColor: colors.surface,
        foregroundColor: colors.onSurface,
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: colors.surfaceContainerHighest.withValues(alpha: 0.75),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(16),
          borderSide: BorderSide.none,
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        backgroundColor: colors.surfaceContainer,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'ReadForge AI',
      debugShowCheckedModeBanner: false,
      themeMode: _theme,
      theme: _visual(Brightness.light),
      darkTheme: _visual(Brightness.dark),
      builder: (context, child) {
        final media = MediaQuery.of(context);
        return MediaQuery(
          data: media.copyWith(
            disableAnimations: media.disableAnimations || _reduceMotion,
          ),
          child: child!,
        );
      },
      home: Builder(
        builder: (context) {
          if (!_ready) return const _Launch();
          if (!_onboarded)
            return _Welcome(
              onStart: () {
                setState(() => _onboarded = true);
                _save();
              },
            );
          return ReadForgeHome(
            repository: widget.repository,
            narration: _narration,
            onStudy:
                readForgeEdition < 2
                    ? null
                    : () => Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder:
                            (_) => LearningCentre(
                              repository: widget.repository,
                              narration: _narration,
                            ),
                      ),
                    ),
            onSettings: () {
              Navigator.of(context).push(
                MaterialPageRoute<void>(
                  builder:
                      (_) => _Settings(
                        narration: _narration,
                        initialTheme: _theme,
                        initialReduced: _reduceMotion,
                        onChanged: (theme, reduced) {
                          setState(() {
                            _theme = theme;
                            _reduceMotion = reduced;
                          });
                          _save();
                        },
                      ),
                ),
              );
            },
          );
        },
      ),
    );
  }
}

class _IdentityMark extends StatelessWidget {
  const _IdentityMark();
  @override
  Widget build(BuildContext context) {
    return Container(
      width: 78,
      height: 78,
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(25),
        gradient: const LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [Color(0xFF7137C8), Color(0xFF2C3886), Color(0xFF147C91)],
        ),
      ),
      child: const Icon(
        Icons.auto_stories_rounded,
        color: Colors.white,
        size: 40,
      ),
    );
  }
}

class _Launch extends StatelessWidget {
  const _Launch();
  @override
  Widget build(BuildContext context) {
    final calm = MediaQuery.of(context).disableAnimations;
    return Scaffold(
      body: Center(
        child: TweenAnimationBuilder<double>(
          tween: Tween(begin: calm ? 1 : 0.84, end: 1),
          duration: calm ? Duration.zero : const Duration(milliseconds: 300),
          builder:
              (_, size, child) => Transform.scale(scale: size, child: child),
          child: const _IdentityMark(),
        ),
      ),
    );
  }
}

class _Welcome extends StatelessWidget {
  const _Welcome({required this.onStart});
  final VoidCallback onStart;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 560),
            child: ListView(
              padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 34),
              shrinkWrap: true,
              children: [
                const Align(
                  alignment: Alignment.centerLeft,
                  child: _IdentityMark(),
                ),
                const SizedBox(height: 25),
                Text(
                  'ReadForge AI',
                  style: t.textTheme.displaySmall?.copyWith(
                    fontWeight: FontWeight.w900,
                    letterSpacing: -1.7,
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  'Listen. Understand. Master.',
                  style: t.textTheme.titleLarge?.copyWith(
                    color: t.colorScheme.primary,
                  ),
                ),
                const SizedBox(height: 24),
                _WelcomeRow(
                  Icons.folder_open,
                  'Bring your documents',
                  readForgeEdition < 2
                      ? 'Import PDF, EPUB or TXT from Android Files, including Drive when available.'
                      : 'Import PDFs, EPUB, TXT, DOCX, PPTX and supported images from Android Files.',
                ),
                const _WelcomeRow(
                  Icons.headphones,
                  'Listen offline',
                  'An installed offline Android voice reads the original extracted text. No account or paid voice is needed.',
                ),
                const _WelcomeRow(
                  Icons.lock_outline,
                  'Your library stays yours',
                  'Documents, annotations and reading positions are stored on this device. ReadForge doesn’t upload them.',
                ),
                const SizedBox(height: 24),
                FilledButton(
                  onPressed: onStart,
                  style: FilledButton.styleFrom(
                    minimumSize: const Size.fromHeight(50),
                  ),
                  child: const Text('Open my library'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _WelcomeRow extends StatelessWidget {
  const _WelcomeRow(this.icon, this.title, this.body);
  final IconData icon;
  final String title, body;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: Card(
      elevation: 0,
      child: ListTile(
        contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
        leading: Icon(icon, color: Theme.of(context).colorScheme.secondary),
        title: Text(title),
        subtitle: Text(body),
      ),
    ),
  );
}

class _Settings extends StatefulWidget {
  const _Settings({
    required this.narration,
    required this.initialTheme,
    required this.initialReduced,
    required this.onChanged,
  });
  final NarrationController narration;
  final ThemeMode initialTheme;
  final bool initialReduced;
  final void Function(ThemeMode, bool) onChanged;
  @override
  State<_Settings> createState() => _SettingsState();
}

class _SettingsState extends State<_Settings> {
  late ThemeMode _theme = widget.initialTheme;
  late bool _reduced = widget.initialReduced;
  List<Map<String, dynamic>>? _voices;
  bool _loadingVoices = false;
  String? _picked;
  Future<void> _loadVoices() async {
    setState(() => _loadingVoices = true);
    final voices = await widget.narration.voices();
    if (!mounted) return;
    setState(() {
      _voices = voices;
      _loadingVoices = false;
    });
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Text('Appearance', style: t.textTheme.headlineSmall),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children:
                ThemeMode.values.map((v) {
                  final label =
                      {
                        ThemeMode.system: 'System',
                        ThemeMode.light: 'Light',
                        ThemeMode.dark: 'Dark',
                      }[v]!;
                  return ChoiceChip(
                    label: Text(label),
                    selected: v == _theme,
                    onSelected: (_) {
                      setState(() => _theme = v);
                      widget.onChanged(_theme, _reduced);
                    },
                  );
                }).toList(),
          ),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('Reduce motion'),
            subtitle: const Text(
              'Avoid decorative transitions and keep reading controls steady.',
            ),
            value: _reduced,
            onChanged: (value) {
              setState(() => _reduced = value);
              widget.onChanged(_theme, _reduced);
            },
          ),
          const SizedBox(height: 14),
          Text('Offline voices', style: t.textTheme.headlineSmall),
          const SizedBox(height: 8),
          const Text(
            'ReadForge only offers Android voices that are installed and do not require a connection. Add voice data in Android’s text-to-speech settings if none are listed.',
          ),
          const SizedBox(height: 10),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              onPressed: _loadingVoices ? null : _loadVoices,
              icon: const Icon(Icons.record_voice_over_outlined),
              label: Text(
                _loadingVoices ? 'Checking voices…' : 'Find offline voices',
              ),
            ),
          ),
          if (_loadingVoices) const LinearProgressIndicator(),
          if (_voices?.isEmpty == true)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 10),
              child: Text(
                widget.narration.error ??
                    'No installed offline voices were reported.',
              ),
            ),
          for (final voice in _voices ?? <Map<String, dynamic>>[])
            if (voice['id'] is String || voice['name'] is String)
              ListTile(
                contentPadding: EdgeInsets.zero,
                leading: Icon(
                  (voice['id'] ?? voice['name']) == _picked
                      ? Icons.check_circle
                      : Icons.circle_outlined,
                ),
                title: Text(
                  (voice['label'] ?? voice['name'] ?? voice['id']).toString(),
                ),
                subtitle: Text(
                  (voice['locale'] ?? voice['language'] ?? 'Offline')
                      .toString(),
                ),
                onTap: () async {
                  final id = (voice['id'] ?? voice['name']).toString();
                  await widget.narration.setVoice(id);
                  if (mounted) setState(() => _picked = id);
                },
              ),
          if (readForgeEdition >= 2)
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: const Icon(Icons.key_outlined),
              title: const Text('Configure AI providers'),
              onTap:
                  () => Navigator.of(context).push(
                    MaterialPageRoute<void>(
                      builder: (_) => const ProviderSettings(),
                    ),
                  ),
            ),
          const Divider(height: 34),
          Text('Privacy', style: t.textTheme.headlineSmall),
          const SizedBox(height: 8),
          Text(
            readForgeEdition < 2
                ? 'Reading and narration run locally without sign-in. Deleting a book removes its in-app copy but does not delete the original in Android Files or Drive.'
                : 'Core reading and narration stay on the device. Online AI is optional and uses only excerpts you agree to share. Deleting a book removes its in-app copy but does not delete the original in Android Files or Drive.',
          ),
        ],
      ),
    );
  }
}
