import { TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { UnassignedShipment } from '@/api/logistics';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';

/** SCR-403 unassigned shipments with the solver's reason; 84 SCR-403.04 expands the list. */
export function UnassignedAlert({ items }: { items: UnassignedShipment[] }) {
  const { t } = useTranslation();
  const [expanded, setExpanded] = React.useState(false);
  const listId = React.useId();
  if (items.length === 0) return null;
  const line = (u: UnassignedShipment) =>
    t('logistics.run.unassigned.item', { number: u.number, summary: u.summary, reason: u.reason });

  return (
    <Alert tone='warning'>
      <TriangleAlert aria-hidden />
      <AlertTitle>{t('logistics.run.unassigned.title', { count: items.length })}</AlertTitle>
      <AlertDescription>
        {expanded ? (
          <ul id={listId} className='flex list-disc flex-col gap-1 pl-4'>
            {items.map(u => (
              <li key={u.number}>{line(u)}</li>
            ))}
            <li className='list-none'>{t('logistics.run.unassigned.hint')}</li>
          </ul>
        ) : (
          <p>
            {line(items[0]!)} {t('logistics.run.unassigned.hint')}
          </p>
        )}
      </AlertDescription>
      <AlertAction>
        <Button
          variant='outline'
          size='sm'
          aria-expanded={expanded}
          aria-controls={listId}
          onClick={() => setExpanded(v => !v)}
        >
          {expanded ? t('logistics.run.unassigned.hide') : t('logistics.run.unassigned.toggle')}
        </Button>
      </AlertAction>
    </Alert>
  );
}
