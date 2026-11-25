import { CalendarClock, Clock, Mail } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAtRiskActionMutation, type AtRiskAction, type AtRiskShipment } from '@/api/logistics';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Textarea } from '@/components/ui/textarea';
import { formatDate } from '@/lib/format';

const MESSAGE_MAX = 500;
const ACTIONS: { id: AtRiskAction; icon: typeof Mail }[] = [
  { id: 'NOTIFY', icon: Mail },
  { id: 'SHIFT_WINDOW', icon: Clock },
  { id: 'REPLAN', icon: CalendarClock },
];

export interface RiskActionDialogProps {
  shipment: AtRiskShipment | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * DLG-410 Działanie dla przesyłki: notify the buyer / shift the window / replan (82), message to the buyer;
 * "Powiadomiono kupującego" (84 DLG-410.01).
 */
export function RiskActionDialog({ shipment, open, onOpenChange }: RiskActionDialogProps) {
  const { t } = useTranslation();
  const mutation = useAtRiskActionMutation();
  const [action, setAction] = React.useState<AtRiskAction>('SHIFT_WINDOW');
  const [message, setMessage] = React.useState('');
  const [touched, setTouched] = React.useState(false);
  const [error, setError] = React.useState<OperationError | null>(null);

  const replanDate = shipment ? formatDate(`${shipment.replanDate}T12:00:00`).slice(0, 5) : '';
  const defaultMessage = React.useCallback(
    (a: AtRiskAction) =>
      shipment
        ? t(`logistics.riskAction.defaults.${a}`, {
            sender: shipment.sender,
            from: shipment.proposedWindow.from,
            to: shipment.proposedWindow.to,
            date: replanDate,
          })
        : '',
    [shipment, t, replanDate]
  );

  React.useEffect(() => {
    if (open && shipment) {
      setAction('SHIFT_WINDOW');
      setMessage(defaultMessage('SHIFT_WINDOW'));
      setTouched(false);
      setError(null);
    }
  }, [open, shipment, defaultMessage]);

  const choose = (next: AtRiskAction) => {
    setAction(next);
    if (!touched) setMessage(defaultMessage(next));
  };

  const submit = async () => {
    if (!shipment || message.length > MESSAGE_MAX) return;
    setError(null);
    try {
      await mutation.mutateAsync({ id: shipment.id, action, message: message.trim() });
      onOpenChange(false);
      toast.success(t(`logistics.riskAction.toast.${action}`, { date: replanDate }));
    } catch {
      setError({ title: t('dialog.operationError') });
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.riskAction.title')}
      description={
        shipment
          ? t('logistics.riskAction.description', {
              number: shipment.number,
              receiver: shipment.receiver,
              risk: t(`logistics.opsStatus.riskLower.${shipment.risk}`),
            })
          : undefined
      }
      submitLabel={t('logistics.riskAction.submit')}
      onSubmit={e => {
        e.preventDefault();
        void submit();
      }}
      submitting={mutation.isPending}
      submitDisabled={!shipment || message.length > MESSAGE_MAX}
      error={error}
    >
      <fieldset className='grid gap-1.5'>
        <legend className='type-body-strong mb-1.5 text-foreground'>{t('logistics.riskAction.action')}</legend>
        <RadioCardGroup value={action} onValueChange={v => choose(v as AtRiskAction)}>
          {ACTIONS.map(({ id, icon }) => (
            <RadioCard
              key={id}
              value={id}
              icon={icon}
              title={t(`logistics.riskAction.options.${id}`)}
              description={
                shipment
                  ? t(`logistics.riskAction.options.${id}Hint`, {
                      from: shipment.proposedWindow.from,
                      to: shipment.proposedWindow.to,
                      date: replanDate,
                    })
                  : undefined
              }
            />
          ))}
        </RadioCardGroup>
      </fieldset>
      <Field
        label={t('logistics.riskAction.message')}
        error={message.length > MESSAGE_MAX ? t('logistics.riskAction.messageMax') : undefined}
      >
        <Textarea
          rows={3}
          value={message}
          maxLength={MESSAGE_MAX + 50}
          onChange={e => {
            setTouched(true);
            setMessage(e.target.value);
          }}
        />
      </Field>
      <p className='type-caption -mt-3 text-right tabular-nums text-muted-foreground' aria-live='polite'>
        {message.length} / {MESSAGE_MAX}
      </p>
    </FormDialog>
  );
}
