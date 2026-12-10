import { Box, ChevronDown, ChevronUp, Cpu, Flame, Shield } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import { getChaosConfig } from '../../lib/api/coreApi';
import { getResilienceStatus } from '../../lib/api/paymentApi';
import type { ChaosMode } from '../../types/api';
import { StatusBadge } from '../shared/StatusBadge';

interface NodeDef {
  id: 'redis' | 'payment' | 'core' | 'kafka' | 'notify' | 'audit';
  label: string;
  sublabel: string;
  plane: 'SYNC' | 'ASYNC';
  pos: [number, number, number];
  size: [number, number, number];
}

const NODES: NodeDef[] = [
  {
    id: 'redis',
    label: 'Redis Lock',
    sublabel: ':6379 Redisson',
    plane: 'SYNC',
    pos: [-4.6, 0.42, 1.4],
    size: [1.05, 0.84, 1.05],
  },
  {
    id: 'payment',
    label: 'payment-service',
    sublabel: ':8081 TX1 / TX2',
    plane: 'SYNC',
    pos: [-2.0, 0.62, 1.1],
    size: [1.35, 1.24, 1.35],
  },
  {
    id: 'core',
    label: 'mock-core-esb',
    sublabel: ':8082 ACID Ledger',
    plane: 'SYNC',
    pos: [1.5, 0.68, 1.1],
    size: [1.45, 1.36, 1.45],
  },
  {
    id: 'kafka',
    label: 'Kafka KRaft',
    sublabel: 'Outbox Events',
    plane: 'ASYNC',
    pos: [-0.4, 0.5, -1.75],
    size: [1.35, 1.0, 1.15],
  },
  {
    id: 'notify',
    label: 'notification-svc',
    sublabel: ':8083 STOMP WS',
    plane: 'ASYNC',
    pos: [3.2, 0.48, -1.2],
    size: [1.18, 0.96, 1.18],
  },
  {
    id: 'audit',
    label: 'audit-service',
    sublabel: ':8084 MinIO WORM',
    plane: 'ASYNC',
    pos: [3.2, 0.48, -2.75],
    size: [1.18, 0.96, 1.18],
  },
];

interface ProjectedLabel {
  id: NodeDef['id'];
  label: string;
  sublabel: string;
  plane: 'SYNC' | 'ASYNC';
  x: number;
  y: number;
  visible: boolean;
}

interface Architecture3DStageProps {
  pulseNonce?: number;
  onOpenChaos?: () => void;
}

export function Architecture3DStage({
  pulseNonce = 0,
  onOpenChaos,
}: Architecture3DStageProps) {
  const [collapsed, setCollapsed] = useState(false);
  const [chaosMode, setChaosMode] = useState<ChaosMode>('NORMAL');
  const [chaosDelayMs, setChaosDelayMs] = useState(0);
  const [breakerState, setBreakerState] = useState<string>('CLOSED');
  const [labels, setLabels] = useState<ProjectedLabel[]>([]);
  const [webglReady, setWebglReady] = useState(true);

  const containerRef = useRef<HTMLDivElement | null>(null);
  const chaosRef = useRef<ChaosMode>('NORMAL');
  const breakerRef = useRef<string>('CLOSED');
  const burstBoostRef = useRef<number>(0);

  useEffect(() => {
    chaosRef.current = chaosMode;
  }, [chaosMode]);

  useEffect(() => {
    breakerRef.current = breakerState;
  }, [breakerState]);

  useEffect(() => {
    if (pulseNonce > 0) {
      burstBoostRef.current = 1.0;
    }
  }, [pulseNonce]);

  const pollTelemetry = useCallback(async () => {
    const [chaosRes, cbRes] = await Promise.all([getChaosConfig(), getResilienceStatus()]);
    if (chaosRes.ok && chaosRes.data) {
      setChaosMode(chaosRes.data.mode);
      setChaosDelayMs(chaosRes.data.delayMs);
    }
    if (cbRes.ok && cbRes.data) {
      setBreakerState(cbRes.data.circuitBreaker.state);
    }
  }, []);

  useEffect(() => {
    void pollTelemetry();
    const id = window.setInterval(() => {
      void pollTelemetry();
    }, 3000);
    return () => window.clearInterval(id);
  }, [pollTelemetry]);

  useEffect(() => {
    if (collapsed) return;
    const container = containerRef.current;
    if (!container) return;

    let renderer: THREE.WebGLRenderer;
    try {
      renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'high-performance' });
    } catch {
      setWebglReady(false);
      return;
    }

    const width = container.clientWidth || 960;
    const height = container.clientHeight || 248;
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.setSize(width, height);
    container.innerHTML = '';
    container.appendChild(renderer.domElement);

    const scene = new THREE.Scene();

    const camera = new THREE.PerspectiveCamera(32, width / height, 0.1, 100);
    const lookTarget = new THREE.Vector3(-0.2, 0.35, -0.35);
    const baseCamOffset = new THREE.Vector3(0.3, 5.85, 9.25);
    const getAspectScale = (w: number, h: number) => {
      const aspect = w / Math.max(1, h);
      return Math.max(1, Math.min(2.35, 2.5 / Math.max(0.9, aspect)));
    };
    const initialScale = getAspectScale(width, height);
    camera.position.copy(lookTarget).addScaledVector(baseCamOffset, initialScale);
    camera.lookAt(lookTarget);

    // Architectural studio lighting
    const ambient = new THREE.AmbientLight(0xffffff, 0.85);
    scene.add(ambient);

    const keyLight = new THREE.DirectionalLight(0xf4f4f5, 1.35);
    keyLight.position.set(5, 9, 6);
    scene.add(keyLight);

    const rimLight = new THREE.DirectionalLight(0x10b981, 0.65);
    rimLight.position.set(-6, 5, -5);
    scene.add(rimLight);

    // Subtle precision floor grid
    const grid = new THREE.GridHelper(16, 24, 0x27272a, 0x18181b);
    grid.position.y = -0.01;
    scene.add(grid);

    const disposables: Array<{ dispose: () => void }> = [];

    // Build sculpted 3D monolith nodes + edge wireframes + base telemetry rings
    const nodeGroups: Record<string, { group: THREE.Group; edgeMat: THREE.LineBasicMaterial; ringMat: THREE.MeshBasicMaterial }> = {};

    for (const def of NODES) {
      const group = new THREE.Group();
      group.position.set(def.pos[0], def.pos[1], def.pos[2]);

      const boxGeo = new THREE.BoxGeometry(def.size[0], def.size[1], def.size[2]);
      const boxMat = new THREE.MeshStandardMaterial({
        color: def.plane === 'SYNC' ? 0x16161a : 0x13161c,
        roughness: 0.32,
        metalness: 0.68,
      });
      const mesh = new THREE.Mesh(boxGeo, boxMat);
      group.add(mesh);

      const edgesGeo = new THREE.EdgesGeometry(boxGeo);
      const accentHex = def.plane === 'SYNC' ? 0x10b981 : 0x38bdf8;
      const edgeMat = new THREE.LineBasicMaterial({
        color: accentHex,
        transparent: true,
        opacity: 0.72,
      });
      const wireframe = new THREE.LineSegments(edgesGeo, edgeMat);
      group.add(wireframe);

      // Base status pad on floor
      const ringGeo = new THREE.RingGeometry(def.size[0] * 0.56, def.size[0] * 0.68, 32);
      const ringMat = new THREE.MeshBasicMaterial({
        color: accentHex,
        side: THREE.DoubleSide,
        transparent: true,
        opacity: 0.42,
      });
      const ring = new THREE.Mesh(ringGeo, ringMat);
      ring.rotation.x = -Math.PI / 2;
      ring.position.y = -def.size[1] / 2 + 0.02;
      group.add(ring);

      scene.add(group);
      nodeGroups[def.id] = { group, edgeMat, ringMat };
      disposables.push(boxGeo, boxMat, edgesGeo, edgeMat, ringGeo, ringMat);
    }

    // Circuit Breaker 3D Barrier Shield between Payment (-2.0) and Core (1.5)
    const shieldGeo = new THREE.BoxGeometry(0.1, 1.55, 1.85);
    const shieldMat = new THREE.MeshBasicMaterial({
      color: 0xef4444,
      transparent: true,
      opacity: 0,
    });
    const shieldMesh = new THREE.Mesh(shieldGeo, shieldMat);
    shieldMesh.position.set(-0.25, 0.75, 1.1);
    const shieldEdgeGeo = new THREE.EdgesGeometry(shieldGeo);
    const shieldEdgeMat = new THREE.LineBasicMaterial({
      color: 0xf87171,
      transparent: true,
      opacity: 0,
    });
    shieldMesh.add(new THREE.LineSegments(shieldEdgeGeo, shieldEdgeMat));
    scene.add(shieldMesh);
    disposables.push(shieldGeo, shieldMat, shieldEdgeGeo, shieldEdgeMat);

    // Connection conduits (pipelines)
    interface Conduit {
      from: THREE.Vector3;
      to: THREE.Vector3;
      kind: 'redis' | 'core' | 'outbox' | 'notify' | 'audit';
      color: number;
    }

    const conduits: Conduit[] = [
      {
        from: new THREE.Vector3(-4.6, 0.35, 1.4),
        to: new THREE.Vector3(-2.0, 0.35, 1.1),
        kind: 'redis',
        color: 0x10b981,
      },
      {
        from: new THREE.Vector3(-2.0, 0.45, 1.1),
        to: new THREE.Vector3(1.5, 0.45, 1.1),
        kind: 'core',
        color: 0x10b981,
      },
      {
        from: new THREE.Vector3(-2.0, 0.35, 1.1),
        to: new THREE.Vector3(-0.4, 0.35, -1.75),
        kind: 'outbox',
        color: 0x38bdf8,
      },
      {
        from: new THREE.Vector3(-0.4, 0.35, -1.75),
        to: new THREE.Vector3(3.2, 0.35, -1.2),
        kind: 'notify',
        color: 0x38bdf8,
      },
      {
        from: new THREE.Vector3(-0.4, 0.35, -1.75),
        to: new THREE.Vector3(3.2, 0.35, -2.75),
        kind: 'audit',
        color: 0x38bdf8,
      },
    ];

    for (const c of conduits) {
      const lineGeo = new THREE.BufferGeometry().setFromPoints([c.from, c.to]);
      const lineMat = new THREE.LineBasicMaterial({
        color: c.color,
        transparent: true,
        opacity: 0.28,
      });
      scene.add(new THREE.Line(lineGeo, lineMat));
      disposables.push(lineGeo, lineMat);
    }

    // Animated Data Packets traveling along the 5 conduits
    const packetGeo = new THREE.SphereGeometry(0.085, 12, 12);
    disposables.push(packetGeo);

    interface Packet {
      mesh: THREE.Mesh;
      mat: THREE.MeshBasicMaterial;
      conduit: Conduit;
      t: number;
      speed: number;
    }

    const packets: Packet[] = [];
    conduits.forEach((conduit, idx) => {
      const count = conduit.kind === 'core' ? 3 : 2;
      for (let i = 0; i < count; i++) {
        const mat = new THREE.MeshBasicMaterial({ color: conduit.color });
        const mesh = new THREE.Mesh(packetGeo, mat);
        scene.add(mesh);
        disposables.push(mat);
        packets.push({
          mesh,
          mat,
          conduit,
          t: (i / count + idx * 0.13) % 1,
          speed: conduit.kind === 'core' ? 0.44 : 0.34,
        });
      }
    });

    // Subtle pointer-driven camera parallax
    let targetOffsetX = 0;
    let targetOffsetY = 0;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    const handlePointerMove = (e: PointerEvent) => {
      if (reducedMotion) return;
      const rect = container.getBoundingClientRect();
      const nx = ((e.clientX - rect.left) / rect.width) * 2 - 1;
      const ny = ((e.clientY - rect.top) / rect.height) * 2 - 1;
      targetOffsetX = nx * 0.85;
      targetOffsetY = -ny * 0.38;
    };

    const handlePointerLeave = () => {
      targetOffsetX = 0;
      targetOffsetY = 0;
    };

    container.addEventListener('pointermove', handlePointerMove);
    container.addEventListener('pointerleave', handlePointerLeave);

    let currentW = width;
    let currentH = height;
    const resizeObserver = new ResizeObserver((entries) => {
      const entry = entries[0];
      if (!entry) return;
      const w = Math.max(220, Math.floor(entry.contentRect.width));
      const h = Math.max(180, Math.floor(entry.contentRect.height));
      currentW = w;
      currentH = h;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    resizeObserver.observe(container);

    let rafId = 0;
    let lastTime = performance.now();
    let labelTick = 0;
    const projVec = new THREE.Vector3();

    const animate = (now: number) => {
      const dt = Math.min(0.05, (now - lastTime) / 1000);
      lastTime = now;

      // Smoothly decay burst boost from user transfer actions
      if (burstBoostRef.current > 0) {
        burstBoostRef.current = Math.max(0, burstBoostRef.current - dt * 0.65);
      }

      // Camera parallax interpolation + responsive framing for narrow viewports
      const camScale = getAspectScale(currentW, currentH);
      const desiredX = lookTarget.x + baseCamOffset.x * camScale + targetOffsetX;
      const desiredY = lookTarget.y + baseCamOffset.y * camScale + targetOffsetY;
      const desiredZ = lookTarget.z + baseCamOffset.z * camScale;
      camera.position.x += (desiredX - camera.position.x) * 0.06;
      camera.position.y += (desiredY - camera.position.y) * 0.06;
      camera.position.z += (desiredZ - camera.position.z) * 0.08;
      camera.lookAt(lookTarget);

      const mode = chaosRef.current;
      const cbState = breakerRef.current;
      const isBlocked = mode === 'CORE_DOWN' || cbState === 'OPEN' || cbState === 'FORCED_OPEN';
      const isDegraded =
        mode === 'HIGH_LATENCY' || mode === 'TIMEOUT_AFTER_DEBIT' || cbState === 'HALF_OPEN';

      // Dynamic Core ESB node color & subtle elevation breath
      const coreVisual = nodeGroups.core;
      if (coreVisual) {
        const coreHex = isBlocked ? 0xef4444 : isDegraded ? 0xf59e0b : 0x10b981;
        coreVisual.edgeMat.color.setHex(coreHex);
        coreVisual.ringMat.color.setHex(coreHex);
        coreVisual.ringMat.opacity = isBlocked ? 0.7 : 0.45;
      }

      // Circuit Breaker 3D barrier visibility
      const targetShieldOpacity = isBlocked ? 0.24 : 0;
      shieldMat.opacity += (targetShieldOpacity - shieldMat.opacity) * 0.14;
      shieldEdgeMat.opacity += ((isBlocked ? 0.9 : 0) - shieldEdgeMat.opacity) * 0.14;

      // Update live packet positions
      const speedMult = 1 + burstBoostRef.current * 1.9;
      for (const p of packets) {
        let localSpeed = p.speed * speedMult;
        if (p.conduit.kind === 'core' && isDegraded) {
          localSpeed *= 0.35;
        }
        p.t = (p.t + dt * localSpeed) % 1;

        if (p.conduit.kind === 'core' && isBlocked) {
          // Deflect off the Circuit Breaker shield halfway between Payment and Core!
          const bounceT = p.t < 0.5 ? p.t : 1 - p.t;
          p.mesh.position.lerpVectors(p.conduit.from, p.conduit.to, bounceT * 0.92);
          p.mat.color.setHex(0xef4444);
        } else {
          p.mesh.position.lerpVectors(p.conduit.from, p.conduit.to, p.t);
          if (p.conduit.kind === 'core') {
            p.mat.color.setHex(isDegraded ? 0xf59e0b : 0x34d399);
          }
        }
      }

      renderer.render(scene, camera);

      // Project 3D node headers to crisp HTML HUD coordinates (~20fps update for zero React thrash)
      labelTick += 1;
      if (labelTick % 3 === 1) {
        const nextLabels: ProjectedLabel[] = NODES.map((def) => {
          projVec.set(def.pos[0], def.pos[1] + def.size[1] * 0.65, def.pos[2]);
          projVec.project(camera);
          const x = (projVec.x * 0.5 + 0.5) * currentW;
          const y = (-projVec.y * 0.5 + 0.5) * currentH;
          return {
            id: def.id,
            label: def.label,
            sublabel: def.sublabel,
            plane: def.plane,
            x,
            y,
            visible: projVec.z < 1,
          };
        });
        setLabels(nextLabels);
      }

      rafId = window.requestAnimationFrame(animate);
    };

    rafId = window.requestAnimationFrame(animate);

    return () => {
      window.cancelAnimationFrame(rafId);
      resizeObserver.disconnect();
      container.removeEventListener('pointermove', handlePointerMove);
      container.removeEventListener('pointerleave', handlePointerLeave);
      disposables.forEach((d) => d.dispose());
      renderer.dispose();
    };
  }, [collapsed]);

  const isBlocked =
    chaosMode === 'CORE_DOWN' || breakerState === 'OPEN' || breakerState === 'FORCED_OPEN';

  return (
    <section className="overflow-hidden rounded-xl border border-zinc-800/90 bg-[#111115]">
      {/* Header Strip */}
      <div className="flex flex-wrap items-center justify-between gap-2.5 border-b border-zinc-800/80 px-4 py-3 sm:gap-3 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-md border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
            <Box className="h-3.5 w-3.5" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-1.5 sm:gap-2">
              <h2 className="text-xs font-semibold tracking-tight text-zinc-100">
                3D Live Two-Plane Topology
              </h2>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-1.5 py-0.5 font-mono text-[10px] text-zinc-400">
                WebGL Telemetry
              </span>
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-1.5 sm:gap-2">
          <button
            type="button"
            onClick={onOpenChaos}
            className="inline-flex items-center gap-1.5 rounded-md border border-zinc-800 bg-zinc-900/80 px-2.5 py-1 text-[11px] text-zinc-300 transition-colors duration-150 hover:border-zinc-700 hover:bg-zinc-800/80"
            title="Inspect Chaos & Circuit Breaker state"
          >
            <Flame className="h-3 w-3 text-amber-400" strokeWidth={1.75} />
            <span className="text-zinc-400">Core:</span>
            <StatusBadge status={chaosMode} className="px-1.5 py-0 text-[10px]" />
            {chaosDelayMs > 0 && (
              <span className="font-mono text-[10px] tabular-nums text-amber-400">
                +{chaosDelayMs}ms
              </span>
            )}
          </button>

          <div className="inline-flex items-center gap-1.5 rounded-md border border-zinc-800 bg-zinc-900/80 px-2.5 py-1 text-[11px] text-zinc-300">
            <Shield className="h-3 w-3 text-emerald-400" strokeWidth={1.75} />
            <span className="text-zinc-400">Breaker:</span>
            <StatusBadge
              status={breakerState}
              forceTone={
                breakerState === 'OPEN'
                  ? 'red'
                  : breakerState === 'HALF_OPEN'
                    ? 'amber'
                    : 'emerald'
              }
              className="px-1.5 py-0 text-[10px]"
            />
          </div>

          <button
            type="button"
            onClick={() => setCollapsed((v) => !v)}
            className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-800 bg-zinc-900 px-2.5 text-[11px] font-medium text-zinc-300 transition-colors duration-150 hover:border-zinc-700 hover:text-zinc-100"
          >
            {collapsed ? (
              <>
                <span>Expand 3D</span>
                <ChevronDown className="h-3.5 w-3.5" strokeWidth={1.75} />
              </>
            ) : (
              <>
                <span>Collapse</span>
                <ChevronUp className="h-3.5 w-3.5" strokeWidth={1.75} />
              </>
            )}
          </button>
        </div>
      </div>

      {/* Interactive 3D Viewport */}
      {!collapsed && (
        <div className="relative w-full select-none bg-[#0b0b0e]">
          {webglReady ? (
            <>
              <div className="relative h-52 w-full sm:h-64">
                <div
                  ref={containerRef}
                  className="h-full w-full touch-pan-y cursor-grab active:cursor-grabbing"
                  aria-label="Interactive 3D microservice topology"
                />

                {/* Crisp Projected Node HUD Tags */}
                <div className="pointer-events-none absolute inset-0 overflow-hidden">
                  {labels.map((lbl) => {
                    if (!lbl.visible) return null;
                    const isCore = lbl.id === 'core';
                    const borderTone =
                      isCore && isBlocked
                        ? 'border-red-500/45 bg-red-950/75 text-red-200'
                        : isCore && chaosMode !== 'NORMAL'
                          ? 'border-amber-500/40 bg-amber-950/75 text-amber-200'
                          : lbl.plane === 'SYNC'
                            ? 'border-emerald-500/30 bg-zinc-950/85 text-zinc-100'
                            : 'border-sky-500/30 bg-zinc-950/85 text-zinc-100';

                    return (
                      <div
                        key={lbl.id}
                        style={{
                          transform: `translate3d(${lbl.x}px, ${lbl.y}px, 0) translate(-50%, -100%)`,
                        }}
                        className={`absolute left-0 top-0 rounded border px-1.5 py-0.5 backdrop-blur-xs sm:px-2 ${borderTone}`}
                      >
                        <div className="whitespace-nowrap font-mono text-[9px] font-semibold leading-tight sm:text-[10px]">
                          {lbl.label}
                        </div>
                        <div className="hidden whitespace-nowrap font-mono text-[9px] leading-tight text-zinc-400 sm:block">
                          {lbl.sublabel}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>

              {/* Bottom Plane Legend: static footer on mobile, overlay on md+ */}
              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-zinc-800/80 bg-zinc-950/90 px-4 py-2 text-[11px] text-zinc-400 md:pointer-events-none md:absolute md:inset-x-4 md:bottom-2.5 md:border-0 md:bg-transparent md:p-0">
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 md:rounded-md md:border md:border-zinc-800/80 md:bg-zinc-950/80 md:px-2.5 md:py-1">
                  <span className="inline-flex items-center gap-1.5">
                    <span className="h-2 w-2 shrink-0 rounded-full bg-emerald-400" />
                    <span>Sync Money Plane (TX1 → ESB → TX2)</span>
                  </span>
                  <span className="inline-flex items-center gap-1.5">
                    <span className="h-2 w-2 shrink-0 rounded-full bg-sky-400" />
                    <span>Async Event Plane (Outbox → Kafka → WORM)</span>
                  </span>
                  {isBlocked && (
                    <span className="inline-flex items-center gap-1.5 font-medium text-red-400">
                      <span className="h-2 w-2 shrink-0 rounded-full bg-red-500" />
                      <span>Circuit Breaker Shield Active (Fail-Fast 503)</span>
                    </span>
                  )}
                </div>
                <span className="hidden rounded-md border border-zinc-800/80 bg-zinc-950/80 px-2 py-1 font-mono text-[10px] text-zinc-500 md:inline-flex md:items-center md:gap-1">
                  <Cpu className="h-3 w-3" strokeWidth={1.5} />
                  Move pointer to orbit perspective
                </span>
              </div>
            </>
          ) : (
            <div className="flex h-52 items-center justify-center px-4 text-center text-xs text-zinc-500 sm:h-64">
              3D WebGL topology unavailable in this browser context.
            </div>
          )}
        </div>
      )}
    </section>
  );
}
