import { Link } from '@tanstack/react-router';
import { Check, Circle } from 'lucide-react';
import type * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStockLevelsQuery } from '@/api/warehouse';
import { useProductsQuery } from '@/api/warehouse/products';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { Section } from '@/components/layout/Section';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access';
import { cn } from '@/lib/utils';

interface Step {
  id: 'warehouse' | 'product' | 'batch';
  done: boolean;
  link: React.ReactNode;
}

/**
 * First steps of a warehouse without stock (WS-1): a warehouse, a product, a first batch. Each step is ticked from
 * data the server returns (a warehouse exists, a product exists, a batch with stock exists), not from clicks. The
 * block stays hidden while the data loads and once all three are done.
 */
export function FirstRunSteps() {
  const { t } = useTranslation();
  const canCreateProduct = useCan('product.create');
  // warehouses may be created by the operator too (WAREHOUSE_WRITE), products only by supervisor and owner
  const canManageWarehouse = useCan('warehouse.manage');
  const canReceive = useCan('warehouseDocs.manage');
  const canImport = useCan('openingStock.import');
  const warehouses = useSellerWarehousesQuery();
  const products = useProductsQuery({ status: 'ACTIVE', page: 0, size: 1 });
  const stock = useStockLevelsQuery();

  if (warehouses.isLoading || products.isLoading || stock.isLoading) return null;
  if (warehouses.isError || products.isError || stock.isError) return null;

  const hasWarehouse = (warehouses.data?.length ?? 0) > 0;
  const hasProduct = (products.data?.totalElements ?? 0) > 0;
  const hasBatch = (stock.data ?? []).some(level => level.batches.length > 0);
  if (hasWarehouse && hasProduct && hasBatch) return null;

  const steps: Step[] = [
    {
      id: 'warehouse',
      done: hasWarehouse,
      link: canManageWarehouse ? (
        <Link
          to='/supplier/inventory/map'
          search={{ dialog: 'DLG-301' }}
          className={buttonVariants({ variant: 'outline', size: 'sm' })}
        >
          {t('warehouse.firstRun.warehouse.action')}
        </Link>
      ) : null,
    },
    {
      id: 'product',
      done: hasProduct,
      link: canCreateProduct ? (
        <Link
          to='/supplier/inventory/products'
          search={{ dialog: 'DLG-320' }}
          className={buttonVariants({ variant: 'outline', size: 'sm' })}
        >
          {t('warehouse.firstRun.product.action')}
        </Link>
      ) : null,
    },
    {
      id: 'batch',
      done: hasBatch,
      link: (
        <span className='flex flex-wrap gap-2'>
          {canReceive ? (
            <Link
              to='/supplier/inventory/documents/new'
              search={{ type: 'PZ' }}
              className={buttonVariants({ variant: 'outline', size: 'sm' })}
            >
              {t('warehouse.firstRun.batch.receive')}
            </Link>
          ) : null}
          {canImport ? (
            <Link
              to='/supplier/inventory/import'
              className={buttonVariants({ variant: 'outline', size: 'sm' })}
            >
              {t('warehouse.firstRun.batch.import')}
            </Link>
          ) : null}
        </span>
      ),
    },
  ];
  const doneCount = steps.filter(s => s.done).length;
  const current = steps.find(s => !s.done)?.id;

  return (
    <Section
      title={t('warehouse.firstRun.title')}
      description={t('warehouse.firstRun.description', { done: doneCount, total: steps.length })}
      data-testid='first-run-steps'
    >
      <ol className='grid gap-3 lg:grid-cols-3'>
        {steps.map((step, index) => (
          <li
            key={step.id}
            data-step={step.id}
            data-done={step.done}
            aria-current={step.id === current ? 'step' : undefined}
            className={cn(
              'flex flex-col gap-2 rounded-md border p-4',
              step.done ? 'border-border bg-muted/40' : 'border-border bg-card',
              step.id === current && 'border-primary'
            )}
          >
            <div className='flex items-center gap-2'>
              {step.done ? (
                <Check aria-hidden className='size-5 rounded-full bg-status-success-bg p-0.5 text-status-success-fg' />
              ) : (
                <Circle aria-hidden className='size-5 text-muted-foreground' />
              )}
              <h3 className='type-body-strong'>
                {index + 1}. {t(`warehouse.firstRun.${step.id}.title`)}
              </h3>
              <span className='sr-only'>
                {step.done ? t('warehouse.firstRun.done') : t('warehouse.firstRun.todo')}
              </span>
            </div>
            <p className='type-caption text-muted-foreground'>{t(`warehouse.firstRun.${step.id}.text`)}</p>
            {!step.done ? step.link : null}
          </li>
        ))}
      </ol>
    </Section>
  );
}
