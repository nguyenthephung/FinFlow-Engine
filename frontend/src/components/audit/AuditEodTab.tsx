import { AuditVerifierPanel } from './AuditVerifierPanel';
import { EodReconciliationPanel } from './EodReconciliationPanel';

interface AuditEodTabProps {
  onInspectXRay: (transferId: string) => void;
}

export function AuditEodTab({ onInspectXRay }: AuditEodTabProps) {
  return (
    <div className="space-y-4 sm:space-y-6">
      <AuditVerifierPanel />
      <EodReconciliationPanel onInspectXRay={onInspectXRay} />
    </div>
  );
}
