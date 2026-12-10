import { CheckCircle2, FileLock2, RefreshCw, ShieldAlert, ShieldCheck } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { getAuditChain, verifyAuditChain } from '../../lib/api/auditApi';
import { formatDateTime } from '../../lib/format';
import type {
  AuditChainResponse,
  AuditVerifyResponse,
  ProblemDetail,
} from '../../types/api';
import { CopyableId } from '../shared/CopyableId';
import { ProblemBanner } from '../shared/ProblemBanner';
import { StatusBadge } from '../shared/StatusBadge';

export function AuditVerifierPanel() {
  const [topic, setTopic] = useState('audit.events');
  const [partitionRaw, setPartitionRaw] = useState('');
  const [chain, setChain] = useState<AuditChainResponse | null>(null);
  const [verifyResult, setVerifyResult] = useState<AuditVerifyResponse | null>(null);
  const [loadingChain, setLoadingChain] = useState(false);
  const [verifying, setVerifying] = useState(false);
  const [problem, setProblem] = useState<ProblemDetail | null>(null);

  const parsedPartition =
    partitionRaw.trim() === '' ? null : Number.parseInt(partitionRaw.trim(), 10);

  const loadChain = useCallback(async () => {
    setLoadingChain(true);
    const res = await getAuditChain({
      topic,
      partition: Number.isFinite(parsedPartition) ? parsedPartition : null,
      limit: 50,
    });
    if (res.ok && res.data) {
      setChain(res.data);
      setProblem(null);
    } else {
      setProblem(res.problem);
    }
    setLoadingChain(false);
  }, [topic, parsedPartition]);

  useEffect(() => {
    void loadChain();
  }, [loadChain]);

  const handleRunVerify = async () => {
    setVerifying(true);
    setProblem(null);
    const res = await verifyAuditChain({
      topic,
      partition: Number.isFinite(parsedPartition) ? parsedPartition : null,
    });
    if (res.ok && res.data) {
      setVerifyResult(res.data);
    } else {
      setProblem(res.problem);
    }
    setVerifying(false);
  };

  const allErrors = verifyResult?.partitions.flatMap((p) => p.errors) ?? [];

  return (
    <section className="rounded-xl border border-zinc-800/90 bg-[#111115]">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-zinc-800/80 px-4 py-3.5 sm:px-5">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-emerald-500/25 bg-emerald-500/10 text-emerald-400">
            <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
          </div>
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-sm font-semibold text-zinc-100">
                Audit Trail Integrity (WORM Hash Chain)
              </h2>
              <span className="rounded border border-zinc-800 bg-zinc-900 px-2 py-0.5 font-mono text-[11px] text-zinc-400">
                POST /api/v1/audit/verify
              </span>
            </div>
            <p className="text-xs text-zinc-400">
              Cryptographic SHA-256 verification against MinIO immutable object storage
            </p>
          </div>
        </div>

        <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
          <select
            aria-label="Audit topic"
            value={topic}
            onChange={(e) => setTopic(e.target.value)}
            className="h-9 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-3 font-mono text-xs text-zinc-200 sm:flex-none"
          >
            <option value="audit.events">audit.events</option>
          </select>

          <input
            type="number"
            min={0}
            placeholder="All partitions"
            value={partitionRaw}
            onChange={(e) => setPartitionRaw(e.target.value)}
            className="h-9 w-28 flex-1 rounded-lg border border-zinc-800 bg-zinc-950 px-3 font-mono text-xs tabular-nums text-zinc-100 placeholder:font-sans placeholder:text-zinc-500 sm:w-32 sm:flex-none"
          />

          <button
            type="button"
            onClick={() => void loadChain()}
            disabled={loadingChain}
            className="inline-flex h-9 items-center justify-center gap-1.5 rounded-lg border border-zinc-800 bg-zinc-900 px-3 text-xs font-medium text-zinc-200 hover:border-zinc-700"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 text-zinc-400 ${loadingChain ? 'animate-spin' : ''}`}
              strokeWidth={1.75}
            />
            <span>Refresh</span>
          </button>

          <button
            type="button"
            onClick={() => void handleRunVerify()}
            disabled={verifying}
            className="inline-flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-emerald-500 px-4 text-xs font-semibold text-zinc-950 transition-colors duration-150 hover:bg-emerald-400 active:scale-[0.99] disabled:opacity-50 sm:w-auto"
          >
            <ShieldCheck className="h-4 w-4" strokeWidth={2} />
            <span>{verifying ? 'Verifying Chain...' : 'Verify Hash Chain'}</span>
          </button>
        </div>
      </div>

      <div className="space-y-4 p-4 sm:p-5">
        {problem && <ProblemBanner problem={problem} onDismiss={() => setProblem(null)} />}

        {/* Integrity Verdict Banner */}
        {verifyResult && (
          <div
            className={`rounded-xl border p-4 text-sm ${
              verifyResult.status === 'VALID'
                ? 'border-emerald-500/35 bg-emerald-950/25'
                : 'border-red-500/35 bg-red-950/30'
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2.5">
                {verifyResult.status === 'VALID' ? (
                  <CheckCircle2 className="h-5 w-5 shrink-0 text-emerald-400" strokeWidth={1.75} />
                ) : (
                  <ShieldAlert className="h-5 w-5 shrink-0 text-red-400" strokeWidth={1.75} />
                )}
                <span
                  className={`text-sm font-semibold ${
                    verifyResult.status === 'VALID' ? 'text-emerald-300' : 'text-red-300'
                  }`}
                >
                  {verifyResult.status === 'VALID'
                    ? 'Hash Chain Valid — Zero Tampering Detected'
                    : 'Tamper Detected in WORM Audit Storage'}
                </span>
                <StatusBadge status={verifyResult.status} />
              </div>

              <div className="flex flex-wrap items-center gap-4 font-mono text-xs tabular-nums text-zinc-300">
                <span>Files: {verifyResult.totalFilesVerified}</span>
                <span>Records: {verifyResult.totalRecordsVerified}</span>
                <span className="text-zinc-400">
                  Verified {formatDateTime(verifyResult.verifiedAt)}
                </span>
              </div>
            </div>

            {verifyResult.partitions.length > 0 && (
              <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-white/10 pt-3">
                {verifyResult.partitions.map((p) => (
                  <div
                    key={p.partition}
                    className="inline-flex items-center gap-2 rounded-lg border border-zinc-800 bg-zinc-950/80 px-2.5 py-1 text-xs"
                  >
                    <span className="font-mono font-medium text-zinc-300">p{p.partition}</span>
                    <StatusBadge status={p.status} />
                    {p.headHash && (
                      <CopyableId value={p.headHash} label={`partition ${p.partition} headHash`} />
                    )}
                  </div>
                ))}
              </div>
            )}

            {allErrors.length > 0 && (
              <div className="mt-3 overflow-x-auto rounded-lg border border-red-500/30 bg-zinc-950/80">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-red-500/20 bg-red-950/40 text-red-300">
                      <th className="px-3 py-2 font-medium">Error</th>
                      <th className="px-3 py-2 font-medium">Object Key</th>
                      <th className="px-3 py-2 text-right font-medium">Line / Offset</th>
                      <th className="px-3 py-2 font-medium">Expected vs Actual Hash</th>
                      <th className="px-3 py-2 font-medium">Detail</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-zinc-800/70">
                    {allErrors.map((err, idx) => (
                      <tr key={idx}>
                        <td className="px-3 py-2 font-mono font-medium text-red-400">
                          {err.errorType}
                        </td>
                        <td className="px-3 py-2 font-mono text-zinc-300">
                          {err.objectKey ?? '—'}
                        </td>
                        <td className="px-3 py-2 text-right font-mono tabular-nums text-zinc-300">
                          L{err.lineNumber ?? '—'} / #{err.offset ?? '—'}
                        </td>
                        <td className="px-3 py-2">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <CopyableId value={err.expectedHash} label="expectedHash" />
                            <span className="text-zinc-500">vs</span>
                            <CopyableId value={err.actualHash} label="actualHash" />
                          </div>
                        </td>
                        <td className="px-3 py-2 text-zinc-400">{err.detail ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}

        {/* Partition Checkpoints Strip */}
        {chain && chain.checkpoints.length > 0 && (
          <div className="flex flex-wrap items-center gap-2">
            {chain.checkpoints.map((cp) => (
              <div
                key={`${cp.topic}-${cp.partition}`}
                className="flex flex-wrap items-center gap-2.5 rounded-lg border border-zinc-800 bg-zinc-950/70 px-3 py-1.5 text-xs"
              >
                <span className="font-mono font-semibold text-zinc-100">p{cp.partition}</span>
                <span className="font-mono tabular-nums text-zinc-400">
                  offset {cp.lastOffset}
                </span>
                <span className="font-mono tabular-nums text-zinc-400">
                  {cp.totalRecords} recs
                </span>
                <CopyableId value={cp.lastHash} label="checkpoint lastHash" />
              </div>
            ))}
          </div>
        )}

        {/* Hash Chain Records Table */}
        <div className="overflow-hidden rounded-xl border border-zinc-800">
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-xs whitespace-nowrap">
              <thead>
                <tr className="border-b border-zinc-800/80 bg-zinc-950/60 text-zinc-400">
                  <th className="px-4 py-3 font-medium">Part / Offset</th>
                  <th className="px-4 py-3 font-medium">Object Key</th>
                  <th className="px-4 py-3 font-medium">Event Type</th>
                  <th className="px-4 py-3 font-medium">Aggregate ID</th>
                  <th className="px-4 py-3 font-medium">Previous Hash</th>
                  <th className="px-4 py-3 font-medium">SHA-256 Hash</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-zinc-800/70">
                {!chain || chain.records.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-6 py-10 text-center">
                      <div className="mx-auto flex max-w-xs flex-col items-center gap-2">
                        <div className="flex h-10 w-10 items-center justify-center rounded-full border border-zinc-800 bg-zinc-900 text-zinc-500">
                          <FileLock2 className="h-5 w-5" strokeWidth={1.5} />
                        </div>
                        <p className="text-sm font-medium text-zinc-300">
                          {loadingChain ? 'Loading audit chain...' : 'No WORM audit records yet'}
                        </p>
                        <p className="text-xs text-zinc-500">
                          Completed transfers publish audit events that flush into MinIO WORM batches.
                        </p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  chain.records.map((row) => {
                    const eventType =
                      typeof row.record?.eventType === 'string' ? row.record.eventType : '—';
                    const aggregateId =
                      typeof row.record?.aggregateId === 'string' ? row.record.aggregateId : null;
                    return (
                      <tr
                        key={`${row.partition}-${row.offset}`}
                        className="transition-colors duration-150 hover:bg-zinc-900/60"
                      >
                        <td className="px-4 py-2.5 font-mono tabular-nums text-zinc-300">
                          p{row.partition} / {row.offset}
                        </td>
                        <td
                          className="max-w-[200px] truncate px-4 py-2.5 font-mono text-zinc-400"
                          title={row.objectKey}
                        >
                          {row.objectKey}
                        </td>
                        <td className="px-4 py-2.5 font-mono font-medium text-zinc-200">
                          {eventType}
                        </td>
                        <td className="px-4 py-2.5">
                          <CopyableId value={aggregateId} label="aggregateId" />
                        </td>
                        <td className="px-4 py-2.5">
                          <CopyableId value={row.prevHash} label="prevHash" head={8} tail={6} />
                        </td>
                        <td className="px-4 py-2.5">
                          <CopyableId value={row.hash} label="SHA-256 hash" head={8} tail={6} />
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </section>
  );
}
