import { ChaosControlPanel } from './ChaosControlPanel';
import { CircuitBreakerPanel } from './CircuitBreakerPanel';
import { RecoveryOpsPanel } from './RecoveryOpsPanel';

interface ChaosResilienceTabProps {
  onInspectXRay: (transferId: string) => void;
}

export function ChaosResilienceTab({ onInspectXRay }: ChaosResilienceTabProps) {
  return (
    <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
      <div className="lg:col-span-6">
        <ChaosControlPanel />
      </div>
      <div className="lg:col-span-6">
        <CircuitBreakerPanel />
      </div>
      <div className="lg:col-span-12">
        <RecoveryOpsPanel onInspectXRay={onInspectXRay} />
      </div>
    </div>
  );
}
