import type { ChaosFormPreset } from '../../lib/demoScenarios';
import { ChaosControlPanel } from './ChaosControlPanel';
import { CircuitBreakerPanel } from './CircuitBreakerPanel';
import { RecoveryOpsPanel } from './RecoveryOpsPanel';

interface ChaosResilienceTabProps {
  chaosPreset?: ChaosFormPreset | null;
  onInspectXRay: (transferId: string) => void;
}

export function ChaosResilienceTab({ chaosPreset, onInspectXRay }: ChaosResilienceTabProps) {
  return (
    <div className="grid grid-cols-1 gap-4 sm:gap-6 lg:grid-cols-12">
      <div className="lg:col-span-6">
        <ChaosControlPanel scenarioPreset={chaosPreset} />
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
