import { Check, Loader } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { PlanningRunStatus } from '@/api/logistics';
import { Section } from '@/components/layout/Section';
import { Progress } from '@/components/ui/progress';
import { cn } from '@/lib/utils';

const STEPS: PlanningRunStatus[] = ['QUEUED', 'MATRIX', 'SOLVING'];

/** 82 SCR-402 L: run QUEUED / MATRIX / SOLVING with progress (85 §6: long operation = steps). */
export function RunProgress({ status, progress }: { status: PlanningRunStatus; progress: number }) {
  const { t } = useTranslation();
  const current = STEPS.indexOf(status);

  return (
    <Section
      title={t('logistics.run.progress.title')}
      description={t('logistics.run.progress.hint')}
    >
      <div className='flex flex-col gap-4' aria-live='polite'>
        <p className='type-body-strong text-foreground'>{t(`logistics.run.progress.${status}`)}</p>
        <Progress
          value={progress}
          aria-label={t('logistics.run.progress.label')}
          aria-valuetext={`${progress} %`}
        />
        <ol className='grid gap-2 sm:grid-cols-3'>
          {STEPS.map((step, i) => {
            const done = i < current;
            const active = i === current;
            return (
              <li
                key={step}
                aria-current={active ? 'step' : undefined}
                className={cn(
                  'type-body flex items-center gap-2 rounded-md border px-3 py-2',
                  active ? 'border-primary text-foreground' : 'border-border text-muted-foreground'
                )}
              >
                <span
                  aria-hidden
                  className={cn(
                    'flex size-5 shrink-0 items-center justify-center rounded-full text-xs font-medium',
                    done
                      ? 'bg-primary text-primary-foreground'
                      : active
                        ? 'bg-primary/15 text-primary'
                        : 'bg-muted'
                  )}
                >
                  {done ? (
                    <Check className='size-3' />
                  ) : active ? (
                    <Loader className='size-3 animate-spin' />
                  ) : (
                    i + 1
                  )}
                </span>
                {t(`logistics.run.progress.step.${step}`)}
              </li>
            );
          })}
        </ol>
      </div>
    </Section>
  );
}
