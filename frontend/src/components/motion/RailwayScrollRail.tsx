import { useEffect, useRef, useState, type ReactNode } from 'react';

/**
 * Razor-thin 2px scroll-progress trace updated via rAF without React re-renders.
 */
export function ScrollProgressHairline() {
  const barRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const bar = barRef.current;
    if (!bar) return;

    let rafId = 0;

    const update = () => {
      rafId = 0;
      const doc = document.documentElement;
      const maxScroll = Math.max(1, doc.scrollHeight - window.innerHeight);
      const ratio = Math.min(1, Math.max(0, window.scrollY / maxScroll));
      bar.style.transform = `scaleX(${ratio.toFixed(4)})`;
    };

    const onScroll = () => {
      if (rafId === 0) {
        rafId = window.requestAnimationFrame(update);
      }
    };

    update();
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', onScroll, { passive: true });

    return () => {
      if (rafId !== 0) window.cancelAnimationFrame(rafId);
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
    };
  }, []);

  return (
    <div
      aria-hidden="true"
      className="pointer-events-none absolute inset-x-0 bottom-0 h-[2px] overflow-hidden bg-transparent"
    >
      <div
        ref={barRef}
        style={{ transform: 'scaleX(0)', transformOrigin: 'left center' }}
        className="h-full w-full bg-gradient-to-r from-violet-500 via-violet-400 to-emerald-400 opacity-85"
      />
    </div>
  );
}

interface RailwayRailTrackProps {
  children: ReactNode;
}

/**
 * Vertical Railway track spine on desktop (`lg+`) with a scroll-driven capsule
 * that glides along the track as the user scrolls down the architecture view.
 */
export function RailwayRailTrack({ children }: RailwayRailTrackProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const capsuleRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const container = containerRef.current;
    const capsule = capsuleRef.current;
    if (!container || !capsule) return;

    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (reducedMotion) return;

    let rafId = 0;

    const update = () => {
      rafId = 0;
      const rect = container.getBoundingClientRect();
      const totalTravel = Math.max(1, rect.height - 84);
      // Center of viewport drives capsule position along the container height
      const viewportFocus = window.innerHeight * 0.42;
      const rawOffset = viewportFocus - rect.top;
      const clamped = Math.min(totalTravel, Math.max(16, rawOffset));
      capsule.style.transform = `translate3d(-50%, ${clamped.toFixed(1)}px, 0)`;
    };

    const onScroll = () => {
      if (rafId === 0) {
        rafId = window.requestAnimationFrame(update);
      }
    };

    update();
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', onScroll, { passive: true });

    return () => {
      if (rafId !== 0) window.cancelAnimationFrame(rafId);
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
    };
  }, []);

  return (
    <div ref={containerRef} className="relative lg:pl-12">
      {/* Desktop Vertical Rail Line + Gliding Capsule */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute top-0 bottom-0 left-4 hidden w-px bg-gradient-to-b from-violet-500/35 via-[#2e2a45] to-emerald-500/30 lg:block"
      >
        <div
          ref={capsuleRef}
          style={{ transform: 'translate3d(-50%, 16px, 0)' }}
          className="absolute top-0 left-1/2 flex h-11 w-3.5 flex-col items-center justify-center gap-1 rounded-full border border-violet-400/50 bg-[#181622] py-1 shadow-[0_0_14px_rgba(139,92,246,0.35)]"
        >
          <span className="h-1 w-1 rounded-full bg-violet-300" />
          <span className="h-1 w-1 rounded-full bg-violet-400/70" />
          <span className="h-1 w-1 rounded-full bg-emerald-400" />
        </div>
      </div>

      <div className="space-y-12 sm:space-y-16">{children}</div>
    </div>
  );
}

interface RailwayRailStationProps {
  badge: string;
  tone?: 'violet' | 'emerald' | 'amber';
  children: ReactNode;
}

/**
 * Station marker along the vertical Railway track that lights up as it enters the viewport.
 */
export function RailwayRailStation({
  badge,
  tone = 'violet',
  children,
}: RailwayRailStationProps) {
  const ref = useRef<HTMLElement | null>(null);
  const [active, setActive] = useState(false);

  useEffect(() => {
    const node = ref.current;
    if (!node || typeof IntersectionObserver === 'undefined') {
      setActive(true);
      return;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            setActive(true);
          }
        }
      },
      { threshold: 0.12, rootMargin: '0px 0px -15% 0px' },
    );

    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  const ringClass =
    tone === 'emerald'
      ? active
        ? 'border-emerald-400 bg-emerald-500/20 shadow-[0_0_16px_rgba(16,185,129,0.35)]'
        : 'border-[#2f2b42] bg-[#181622]'
      : tone === 'amber'
        ? active
          ? 'border-amber-400 bg-amber-500/20 shadow-[0_0_16px_rgba(245,158,11,0.35)]'
          : 'border-[#2f2b42] bg-[#181622]'
        : active
          ? 'border-violet-400 bg-violet-500/20 shadow-[0_0_16px_rgba(139,92,246,0.35)]'
          : 'border-[#2f2b42] bg-[#181622]';

  const dotClass =
    tone === 'emerald'
      ? active
        ? 'bg-emerald-400'
        : 'bg-zinc-600'
      : tone === 'amber'
        ? active
          ? 'bg-amber-400'
          : 'bg-zinc-600'
        : active
          ? 'bg-violet-400'
          : 'bg-zinc-600';

  const pillClass =
    tone === 'emerald'
      ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300'
      : tone === 'amber'
        ? 'border-amber-500/30 bg-amber-500/10 text-amber-300'
        : 'border-violet-500/30 bg-violet-500/12 text-violet-300';

  return (
    <section ref={ref} className="relative">
      {/* Station Ring Node on Left Track (desktop) */}
      <div
        aria-hidden="true"
        className={`absolute top-1 hidden h-8 w-8 -translate-x-1/2 items-center justify-center rounded-full border transition-colors duration-300 lg:-left-8 lg:flex ${ringClass}`}
      >
        <span className={`h-2.5 w-2.5 rounded-full transition-colors duration-300 ${dotClass}`} />
      </div>

      <div className="mb-4 flex items-center justify-between gap-2">
        <span
          className={`inline-flex items-center gap-1.5 rounded-md border px-2.5 py-0.5 font-mono text-[11px] font-medium ${pillClass}`}
        >
          {badge}
        </span>
      </div>

      {children}
    </section>
  );
}
