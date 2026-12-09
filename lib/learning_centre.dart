import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'ai/ai_hub.dart';
import 'edition.dart';
import 'live/live.dart';
import 'repository.dart';
import 'study/study_hub.dart';

class LearningCentre extends StatelessWidget {
  const LearningCentre({
    super.key,
    required this.repository,
    required this.narration,
  });
  final ReadingRepository repository;
  final NarrationController narration;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    void show(Widget page) => Navigator.of(
      context,
    ).push(MaterialPageRoute<void>(builder: (_) => page));
    return Scaffold(
      appBar: AppBar(title: const Text('Learning centre')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text(
            'Study your way.',
            style: theme.textTheme.displaySmall?.copyWith(
              fontWeight: FontWeight.w900,
            ),
          ),
          const SizedBox(height: 8),
          const Text(
            'ReadForge keeps your core library offline. You choose when a selected excerpt is sent to an online AI provider.',
          ),
          const SizedBox(height: 20),
          _ToolTile(
            icon: Icons.sticky_note_2_outlined,
            title: 'Offline study notebook',
            text:
                readForgeEdition >= 4
                    ? 'Review flashcards, plan study, and build editable mind maps.'
                    : 'Read and save your study materials on this device.',
            badge: 'OFFLINE',
            onTap:
                () => show(
                  StudyHub(repository: repository, edition: readForgeEdition),
                ),
          ),
          _ToolTile(
            icon: Icons.auto_awesome_outlined,
            title: 'AI study assistant',
            text:
                'Ask about a document, create cited notes, or practice with a graded quiz.',
            badge: 'GEMINI KEY',
            onTap:
                () => show(AiHub(repository: repository, narration: narration)),
          ),
          if (readForgeEdition >= 3)
            _ToolTile(
              icon: Icons.graphic_eq,
              title: 'Live voice lecturer',
              text:
                  'Have a two-way conversation about a selected page using optional audio.',
              badge: 'GEMINI LIVE',
              onTap: () {
                if (narration.playing) narration.pause();
                show(LiveLecturer(repository: repository));
              },
            ),
          const SizedBox(height: 18),
          OutlinedButton.icon(
            onPressed: () => show(const ProviderSettings()),
            icon: const Icon(Icons.key_outlined),
            label: const Text('Configure AI keys'),
          ),
        ],
      ),
    );
  }
}

class _ToolTile extends StatelessWidget {
  const _ToolTile({
    required this.icon,
    required this.title,
    required this.text,
    required this.badge,
    required this.onTap,
  });
  final IconData icon;
  final String title, text, badge;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Card(
    margin: const EdgeInsets.only(bottom: 12),
    elevation: 0,
    child: ListTile(
      onTap: onTap,
      contentPadding: const EdgeInsets.fromLTRB(15, 10, 13, 10),
      leading: Icon(icon, color: Theme.of(context).colorScheme.secondary),
      title: Text(title),
      subtitle: Text('$text\n$badge'),
      trailing: const Icon(Icons.chevron_right),
    ),
  );
}

class ProviderSettings extends StatefulWidget {
  const ProviderSettings({super.key});
  @override
  State<ProviderSettings> createState() => _ProviderSettingsState();
}

class _ProviderSettingsState extends State<ProviderSettings> {
  static const _vault = MethodChannel('readforge/credentials');
  final Map<String, bool> _stored = {};
  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    for (final p in ['gemini', 'elevenlabs']) {
      try {
        final stored =
            await _vault.invokeMethod<bool>('has', {'provider': p}) ?? false;
        if (mounted) setState(() => _stored[p] = stored);
      } catch (_) {
        if (mounted) setState(() => _stored[p] = false);
      }
    }
  }

  Future<void> _open(String p, String label) async {
    var entry = '';
    final key = await showDialog<String>(
      context: context,
      builder:
          (context) => AlertDialog(
            title: Text('$label API key'),
            content: TextField(
              obscureText: true,
              enableSuggestions: false,
              autocorrect: false,
              autofocus: true,
              decoration: const InputDecoration(labelText: 'API key'),
              onChanged: (v) => entry = v,
              onSubmitted: (_) => Navigator.pop(context, entry),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('Cancel'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(context, entry),
                child: const Text('Save key'),
              ),
            ],
          ),
    );
    if (key == null || key.trim().isEmpty) return;
    try {
      await _vault.invokeMethod<bool>('set', {
        'provider': p,
        'value': key.trim(),
      });
      if (mounted) setState(() => _stored[p] = true);
    } on PlatformException catch (e) {
      if (mounted)
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.message ?? 'The key could not be saved.')),
        );
    }
  }

  Future<void> _clear(String p) async {
    try {
      await _vault.invokeMethod<bool>('clear', {'provider': p});
      if (mounted) setState(() => _stored[p] = false);
    } on PlatformException catch (e) {
      if (mounted)
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.message ?? 'The key could not be cleared.')),
        );
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('AI configuration')),
    body: ListView(
      padding: const EdgeInsets.all(20),
      children: [
        const Text(
          'Optional. Personal keys are encrypted on this phone. Free offline reading and installed Android voices do not use these keys. Online use is subject to your provider’s quota and pricing.',
        ),
        const SizedBox(height: 16),
        _provider('gemini', 'Google Gemini'),
        if (readForgeEdition >= 3) _provider('elevenlabs', 'ElevenLabs'),
        const SizedBox(height: 20),
        const Text(
          'Saving a key does not send a document. ReadForge asks before sending a selected excerpt or starting a live microphone session.',
        ),
      ],
    ),
  );
  Widget _provider(String provider, String title) => Card(
    child: Column(
      children: [
        ListTile(
          leading: const Icon(Icons.key_outlined),
          title: Text(title),
          subtitle: Text(
            _stored[provider] == true
                ? 'Key saved on this device'
                : 'No key saved',
          ),
        ),
        OverflowBar(
          alignment: MainAxisAlignment.end,
          children: [
            if (_stored[provider] == true)
              TextButton(
                onPressed: () => _clear(provider),
                child: const Text('Clear'),
              ),
            FilledButton.tonal(
              onPressed: () => _open(provider, title),
              child: Text(
                _stored[provider] == true ? 'Replace key' : 'Add key',
              ),
            ),
          ],
        ),
      ],
    ),
  );
}
