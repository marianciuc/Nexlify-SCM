import * as React from 'react';

/** Stops per route (viewBox 720×440 — the MapPanel "Routes" frame of the Figma hero). */
const ROUTES: { color: string; points: [number, number][] }[] = [
  { color: 'var(--route-1)', points: [[80, 380], [160, 300], [260, 260], [330, 180], [420, 160]] },
  { color: 'var(--route-2)', points: [[80, 380], [200, 360], [340, 330], [470, 300], [600, 260]] },
  { color: 'var(--route-3)', points: [[80, 380], [120, 240], [180, 140], [260, 80]] },
  { color: 'var(--route-4)', points: [[80, 380], [300, 400], [480, 390], [640, 360]] },
];

/**
 * Decorative route schematic for the SCR-001 hero (Figma MapPanel Mode=Routes, schematic vectors —
 * map tiles are not tokenised). Colours come from the route-1…4 tokens, so dark mode follows.
 */
export function RouteSchematic({ label }: { label: string }) {
  return (
    <svg viewBox='0 0 720 440' role='img' aria-label={label} className='block h-full w-full' preserveAspectRatio='xMidYMid slice'>
      <rect width='720' height='440' className='fill-muted' />
      <g className='stroke-border' strokeWidth='6' fill='none' strokeLinecap='round'>
        <path d='M0 130 Q360 100 720 150' />
        <path d='M220 0 Q200 220 230 440' />
        <path d='M0 315 Q360 300 720 330' />
        <path d='M530 0 Q520 220 545 440' />
      </g>
      <path d='M460 300 h220 v120 h-220 z' className='fill-status-info-bg' opacity='0.8' />
      {ROUTES.map((route, r) => (
        <g key={r}>
          <polyline points={route.points.map((p) => p.join(',')).join(' ')} fill='none' stroke={route.color} strokeWidth='4' strokeLinejoin='round' />
          {route.points.slice(1).map(([x, y], i) => (
            <g key={i}>
              <circle cx={x} cy={y} r='11' fill={route.color} className='stroke-background' strokeWidth='2' />
              <text x={x} y={y + 4} textAnchor='middle' className='fill-primary-foreground text-[12px] font-medium'>
                {i + 1}
              </text>
            </g>
          ))}
        </g>
      ))}
      <rect x='66' y='366' width='28' height='28' rx='8' className='fill-foreground' />
      <text x='614' y='432' className='fill-muted-foreground text-[12px]'>
        © OpenStreetMap
      </text>
    </svg>
  );
}
