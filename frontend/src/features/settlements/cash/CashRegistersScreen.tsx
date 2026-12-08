import { Link, useNavigate } from '@tanstack/react-router';
import { Landmark, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCashRegisters } from '@/api/billing/settlements';
import type { CashRegisterView } from '@/api/billing/settlements-types';
import { EmptyState } from '@/components/feedback/EmptyState';
import { PageHeader } from '@/components/layout/PageHeader';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Card } from '@/components/ui/card';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';

import { FINANCE_PATHS } from '../finance-paths';

import { CashRegisterDialog } from './CashRegisterDialog';
import { TurnoverIn, TurnoverOut } from './turnover';

function RegisterCard({ register }: { register: CashRegisterView }) {
  const { t } = useTranslation();
  const archived = register.status === 'ARCHIVED';
  return (
    <Link to={FINANCE_PATHS.register(register.id)} className='block rounded-lg focus-visible:outline-none'
    >
      <Card interactive className='gap-4 p-5 shadow-none' data-testid={`register-${register.id}`}>
        <div className='flex items-start justify-between gap-3'>
          <div className='min-w-0'>
            <p className='type-mono text-muted-foreground'>{register.code}</p>
            <p className='type-heading-3 break-words'>{register.name}</p>
          </div>
          {archived ? <StatusChip tone='muted' label={t('settlement.registerStatus.ARCHIVED')} /> : null}
        </div>
        <div>
          <p className='type-caption text-muted-foreground'>{t('settlement.cash.list.balance')}</p>
          <p className='type-heading-2 tabular-nums'>{formatMoney(register.balance)}</p>
        </div>
        <dl className='grid grid-cols-2 gap-x-4 gap-y-2 border-t border-border pt-3 type-caption'>
          <div>
            <dt className='text-muted-foreground'>{t('settlement.cash.list.openFrom')}</dt>
            <dd className='type-body-strong'>{formatDate(register.openFrom)}</dd>
          </div>
          <div>
            <dt className='text-muted-foreground'>{t('settlement.cash.list.today')}</dt>
            <dd className='type-body tabular-nums'>
              <TurnoverIn amount={register.today.in} />
              <span className='mx-1.5 text-muted-foreground'>/</span>
              <TurnoverOut amount={register.today.out} />
            </dd>
          </div>
        </dl>
      </Card>
    </Link>
  );
}

/** SCR-F01 Kasa: a card per cash register (balance, the day the open period starts, today's turnover) and "Nowa kasa". */
export function CashRegistersScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const canManage = useCan('finance.manage');
  const query = useCashRegisters();
  const [creating, setCreating] = React.useState(false);
  const registers = query.data ?? [];

  const newButton = canManage ? (
    <Button type='button' onClick={() => setCreating(true)}>
      <Plus aria-hidden />
      {t('settlement.cash.list.new')}
    </Button>
  ) : null;

  let body: React.ReactNode;
  if (query.isLoading) body = <StateFrame type='loading' loadingPreset='card' loadingCount={3} size='section' />;
  else if (query.isError) body = <StateFrame type='error' onRetry={() => void query.refetch()} size='section' />;
  else if (registers.length === 0) {
    body = (
      <EmptyState
        size='page'
        icon={Landmark}
        title={t('settlement.cash.list.empty.title')}
        description={t(canManage ? 'settlement.cash.list.empty.description' : 'settlement.cash.list.empty.descriptionReadOnly')}
        actions={newButton}
      />
    );
  } else {
    body = (
      <div className='grid gap-4 sm:grid-cols-2 xl:grid-cols-3'>
        {registers.map(r => (
          <RegisterCard key={r.id} register={r} />
        ))}
      </div>
    );
  }

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      <PageHeader
        type='list'
        title={t('settlement.cash.list.title')}
        subtitle={t('settlement.cash.list.subtitle')}
        actions={registers.length > 0 ? newButton : undefined}
      />
      {body}
      <CashRegisterDialog open={creating} onOpenChange={setCreating} onSaved={saved => void navigate({ to: FINANCE_PATHS.register(saved.id) })} />
    </div>
  );
}
