import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

const forgeNavy = Color(0xff07152e);
const forgePurple = Color(0xff7137c8);
const forgeBlue = Color(0xff38bdf8);
const forgeTeal = Color(0xff16cdb5);
const forgeWhite = Color(0xfff7f9fc);

Duration quietMotion(BuildContext context, [int milliseconds = 220]) =>
    Duration(
      milliseconds: MediaQuery.of(context).disableAnimations ? 0 : milliseconds,
    );

AnimationStyle? quietSheet(BuildContext context) =>
    MediaQuery.of(context).disableAnimations
        ? AnimationStyle.noAnimation
        : null;

double readingProgress(int page, int total) =>
    total > 0 ? ((page + 1) / total).clamp(0.0, 1.0).toDouble() : 0.0;

String fileSize(int bytes) {
  if (bytes < 1024) return '$bytes B';
  if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
  return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
}

String safeFailure(Object error, String fallback) {
  if (error is FormatException) return error.message;
  if (error is PlatformException &&
      const {
        'document',
        'too-large',
        'empty',
        'unsupported',
        'no-text',
        'missing-page',
        'access',
        'unreadable',
      }.contains(error.code) &&
      error.message?.trim().isNotEmpty == true) {
    return error.message!;
  }
  return fallback;
}

void say(BuildContext context, String message) {
  if (!context.mounted) return;
  ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
}

class ForgeCard extends StatelessWidget {
  const ForgeCard({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(18),
  });
  final Widget child;
  final EdgeInsets padding;

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: c.surfaceContainerLow,
        border: Border.all(color: c.outlineVariant.withValues(alpha: .62)),
        borderRadius: BorderRadius.circular(23),
      ),
      child: Padding(padding: padding, child: child),
    );
  }
}

class ForgeKicker extends StatelessWidget {
  const ForgeKicker(this.text, {super.key, this.color});
  final String text;
  final Color? color;

  @override
  Widget build(BuildContext context) => Text(
    text.toUpperCase(),
    style: Theme.of(context).textTheme.labelSmall?.copyWith(
      color: color ?? Theme.of(context).colorScheme.primary,
      letterSpacing: 1.65,
      fontWeight: FontWeight.w800,
    ),
  );
}

class BookGlyph extends StatelessWidget {
  const BookGlyph({super.key, required this.kind, this.large = false});
  final String kind;
  final bool large;

  @override
  Widget build(BuildContext context) {
    final k = kind.toUpperCase();
    final (accent, dark, icon) = switch (k) {
      'PDF' => (
        const Color(0xffa981ff),
        const Color(0xff352270),
        Icons.picture_as_pdf_outlined,
      ),
      'EPUB' => (
        const Color(0xff4be7d1),
        const Color(0xff0b4e54),
        Icons.menu_book_rounded,
      ),
      _ => (
        const Color(0xff69ceff),
        const Color(0xff1d458f),
        Icons.article_outlined,
      ),
    };
    return ExcludeSemantics(
      child: Container(
        width: large ? 82 : 52,
        height: large ? 103 : 66,
        decoration: BoxDecoration(
          gradient: LinearGradient(
            colors: [dark, forgeNavy],
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
          ),
          borderRadius: BorderRadius.circular(large ? 19 : 13),
          border: Border.all(color: accent.withValues(alpha: .45)),
        ),
        child: Stack(
          children: [
            Positioned(
              left: 0,
              top: 9,
              bottom: 9,
              child: Container(
                width: large ? 4 : 3,
                color: accent.withValues(alpha: .8),
              ),
            ),
            Center(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(icon, size: large ? 32 : 23, color: accent),
                  const SizedBox(height: 5),
                  Text(
                    k,
                    style: TextStyle(
                      color: accent,
                      fontSize: large ? 11 : 9,
                      letterSpacing: .65,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class ForgeBlank extends StatelessWidget {
  const ForgeBlank({
    super.key,
    required this.icon,
    required this.title,
    required this.body,
    this.label,
    this.onAction,
  });
  final IconData icon;
  final String title, body;
  final String? label;
  final VoidCallback? onAction;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return ForgeCard(
      padding: const EdgeInsets.all(25),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 58,
            height: 58,
            decoration: BoxDecoration(
              color: t.colorScheme.primaryContainer,
              borderRadius: BorderRadius.circular(18),
            ),
            child: Icon(
              icon,
              color: t.colorScheme.onPrimaryContainer,
              size: 28,
            ),
          ),
          const SizedBox(height: 13),
          Text(
            title,
            textAlign: TextAlign.center,
            style: t.textTheme.titleLarge?.copyWith(
              fontWeight: FontWeight.w700,
            ),
          ),
          const SizedBox(height: 7),
          Text(
            body,
            textAlign: TextAlign.center,
            style: t.textTheme.bodyMedium?.copyWith(
              color: t.colorScheme.onSurfaceVariant,
            ),
          ),
          if (label != null && onAction != null) ...[
            const SizedBox(height: 15),
            FilledButton(onPressed: onAction, child: Text(label!)),
          ],
        ],
      ),
    );
  }
}

class ForgeLoading extends StatelessWidget {
  const ForgeLoading(this.label, {super.key});
  final String label;

  @override
  Widget build(BuildContext context) => ForgeCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label, style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 10),
        if (!MediaQuery.of(context).disableAnimations)
          LinearProgressIndicator(semanticsLabel: label),
        const SizedBox(height: 16),
        for (final width in [1.0, .75, .53]) ...[
          FractionallySizedBox(
            widthFactor: width,
            child: DecoratedBox(
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(8),
                color: Theme.of(context).colorScheme.surfaceContainerHighest,
              ),
              child: const SizedBox(height: 9),
            ),
          ),
          const SizedBox(height: 8),
        ],
      ],
    ),
  );
}

class ForgeWidth extends StatelessWidget {
  const ForgeWidth({
    super.key,
    required this.child,
    this.max = 820,
    this.shrinkHeight = false,
  });
  final Widget child;
  final double max;
  final bool shrinkHeight;

  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.topCenter,
    heightFactor: shrinkHeight ? 1 : null,
    child: ConstrainedBox(
      constraints: BoxConstraints(maxWidth: max),
      child: child,
    ),
  );
}
