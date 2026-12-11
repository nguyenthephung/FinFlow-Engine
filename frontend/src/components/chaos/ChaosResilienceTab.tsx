import type { ChaosFormPreset } from '../../lib/demoScenarios';
import { ScrollReveal } from '../motion/ScrollReveal';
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
      <ScrollReveal delayMs={0} className="lg:col-span-6">
        <ChaosControlPanel scenarioPreset={chaosPreset} />
      </ScrollReveal>
      <ScrollReveal delayMs={80} className="lg:col-span-6">
        <CircuitBreakerPanel />
      </ScrollReveal>
      <ScrollReveal delayMs={140} className="lg:col-span-12">
        <RecoveryOpsPanel onInspectXRay={onInspectXRay} />
      </ScrollReveal>
    </div>
  );
}
