import 'dart:math';

import 'package:material_ui/material_ui.dart';

/// Smooth animated equalizer bars indicating live audio streaming from an Omi wearable.
class LiveWaveformBars extends StatefulWidget {
  const LiveWaveformBars({
    super.key,
    required this.active,
    this.color = Colors.white,
    this.barCount = 9,
    this.height = 24,
  });

  final bool active;
  final Color color;
  final int barCount;
  final double height;

  @override
  State<LiveWaveformBars> createState() => _LiveWaveformBarsState();
}

class _LiveWaveformBarsState extends State<LiveWaveformBars>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller;

  @override
  void initState() {
    super.initState();
    _controller = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 1100),
    );
    if (widget.active) {
      _controller.repeat();
    }
  }

  @override
  void didUpdateWidget(covariant LiveWaveformBars oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.active && !_controller.isAnimating) {
      _controller.repeat();
    } else if (!widget.active && _controller.isAnimating) {
      _controller.stop();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      height: widget.height,
      child: AnimatedBuilder(
        animation: _controller,
        builder: (_, __) {
          final double phase = _controller.value * 2 * pi;
          return Row(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.center,
            children: List<Widget>.generate(widget.barCount, (int index) {
              final double factor = widget.active
                  ? (0.28 + 0.72 * (0.5 + 0.5 * sin(phase + index * 0.75)))
                  : 0.22;
              return Container(
                width: 3.5,
                height: (widget.height * factor).clamp(4.0, widget.height),
                margin: const EdgeInsets.symmetric(horizontal: 2),
                decoration: BoxDecoration(
                  color: widget.color.withValues(alpha: widget.active ? 0.92 : 0.45),
                  borderRadius: BorderRadius.circular(4),
                ),
              );
            }),
          );
        },
      ),
    );
  }
}
