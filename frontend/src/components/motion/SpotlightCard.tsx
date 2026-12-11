import type { PointerEvent, ReactNode } from 'react';

interface SpotlightCardProps {
  children: ReactNode;
  className?: string;
  spotColor?: string;
}

/**
 * Zero-re-render pointer-tracked surface sheen for Railway-style depth.
 */
export function SpotlightCard({
  children,
  className = '',
  spotColor = 'rgba(139, 92, 246, 0.12)',
}: SpotlightCardProps) {
  const handlePointerMove = (e: PointerEvent<HTMLDivElement>) => {
    if (e.pointerType !== 'mouse') return;
    const rect = e.currentTarget.getBoundingClientRect();
    e.currentTarget.style.setProperty('--spot-x', `${(e.clientX - rect.left).toFixed(0)}px`);
    e.currentTarget.style.setProperty('--spot-y', `${(e.clientY - rect.top).toFixed(0)}px`);
    e.currentTarget.style.setProperty('--spot-color', spotColor);
    e.currentTarget.style.setProperty('--spot-opacity', '1');
  };

  const handlePointerLeave = (e: PointerEvent<HTMLDivElement>) => {
    e.currentTarget.style.setProperty('--spot-opacity', '0');
  };

  return (
    <div
      onPointerMove={handlePointerMove}
      onPointerLeave={handlePointerLeave}
      className={`railway-spotlight ${className}`}
    >
      {children}
    </div>
  );
}
