import { ScrollReveal } from '../motion/ScrollReveal';
import { AuditVerifierPanel } from './AuditVerifierPanel';
import { EodReconciliationPanel } from './EodReconciliationPanel';

interface AuditEodTabProps {
  onInspectXRay: (transferId: string) => void;
}

export function AuditEodTab({ onInspectXRay }: AuditEodTabProps) {
  return (
    <div className="space-y-4 sm:space-y-6">
      <ScrollReveal delayMs={0}>
        <AuditVerifierPanel />
      </ScrollReveal>
      <ScrollReveal delayMs={90}>
        <EodReconciliationPanel onInspectXRay={onInspectXRay} />
      </ScrollReveal>
    </div>
  );
}
