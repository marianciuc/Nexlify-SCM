import { Building2, CircleCheck, CircleX, Loader, type LucideIcon, RefreshCw, WifiOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

/** Figma `RegistryCheckCard` (22:3062) `State`. */
export type RegistryCheckState = 'OK' | 'Mismatch' | 'Unavailable' | 'Pending';

const STATE_CHIP: Record<RegistryCheckState, { tone: StatusTone; icon: LucideIcon; key: string }> = {
  OK: { tone: 'success', icon: CircleCheck, key: 'domain.registry.state.OK' },
  Mismatch: { tone: 'danger', icon: CircleX, key: 'domain.registry.state.Mismatch' },
  Unavailable: { tone: 'warning', icon: WifiOff, key: 'domain.registry.state.Unavailable' },
  Pending: { tone: 'neutral', icon: Loader, key: 'domain.registry.state.Pending' },
};

export interface RegistryCheckField {
  label: React.ReactNode;
  /** Value from the registry; `null` → "—" (e.g. while Pending). */
  value: React.ReactNode | null;
  /** Identifier rendered in mono (IBAN, NIP, KRS). */
  mono?: boolean;
  /** This field does not match the declared data (Mismatch). */
  mismatch?: boolean;
}

export interface RegistryCheckCardProps extends Omit<React.ComponentProps<'section'>, 'children'> {
  state: RegistryCheckState;
  /** `Biała lista VAT (MF)`, `REGON (GUS)`, `KRS`, `CEIDG`, `VIES`. */
  registry: React.ReactNode;
  fields: ReadonlyArray<RegistryCheckField>;
  /** Footer line: `Sprawdzono 18.11.2026, 11:40` / `Ostatnia próba 11:42 · ponowimy za 15 min`. */
  footnote?: React.ReactNode;
  /** Unavailable: manual retry ("Sprawdź ponownie"). */
  onRetry?: () => void;
  retrying?: boolean;
}

/** Registry check result (SCR-712, SCR-803): VAT white list, REGON, KRS / CEIDG, VIES. */
export function RegistryCheckCard({ state, registry, fields, footnote, onRetry, retrying, className, ...props }: RegistryCheckCardProps) {
  const { t } = useTranslation();
  const chip = STATE_CHIP[state];
  const titleId = React.useId();
  return (
    <section
      data-slot='registry-check-card'
      data-state={state}
      aria-labelledby={titleId}
      aria-busy={state === 'Pending' || undefined}
      className={cn('flex w-full max-w-[320px] flex-col gap-2.5 rounded-lg border border-border bg-card p-4', className)}
      {...props}
    >
      <div className='flex items-start gap-2'>
        <Building2 aria-hidden='true' className='mt-px size-[18px] shrink-0 text-foreground' />
        <h3 id={titleId} className='flex-1 type-body-strong text-foreground'>
          {registry}
        </h3>
        <StatusChip
          tone={chip.tone}
          icon={chip.icon}
          label={t(chip.key)}
          className={cn(state === 'Pending' && '[&>svg]:motion-safe:animate-spin')}
        />
      </div>
      <dl className='flex flex-col gap-2.5'>
        {fields.map((f, i) => (
          <div key={i} className='flex items-start gap-2'>
            <dt className='type-body text-muted-foreground whitespace-nowrap'>{f.label}</dt>
            <dd
              className={cn(
                'flex-1 text-right',
                f.mono ? 'type-mono' : 'type-body',
                f.mismatch ? 'text-destructive' : 'text-foreground'
              )}
            >
              {f.value ?? '—'}
              {f.mismatch ? <span className='sr-only'>{` — ${t('domain.registry.mismatchField')}`}</span> : null}
            </dd>
          </div>
        ))}
      </dl>
      {footnote ? <p className='type-caption text-muted-foreground'>{footnote}</p> : null}
      {state === 'Unavailable' && onRetry ? (
        <Button type='button' variant='outline' size='sm' className='type-body-strong w-fit' onClick={onRetry} disabled={retrying}>
          <RefreshCw aria-hidden='true' className={cn(retrying && 'motion-safe:animate-spin')} />
          {t('domain.registry.retry')}
        </Button>
      ) : null}
    </section>
  );
}

RegistryCheckCard.displayName = 'RegistryCheckCard';
