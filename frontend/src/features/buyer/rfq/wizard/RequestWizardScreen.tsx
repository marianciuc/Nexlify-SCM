import { useNavigate } from '@tanstack/react-router';
import { ArrowRight, Save, Send } from 'lucide-react';
import * as React from 'react';
import { flushSync } from 'react-dom';
import { useTranslation } from 'react-i18next';

import { useCatalogQuery } from '@/api/catalog/offers-queries';
import { fixtureScenario, isScenario } from '@/api/fixture-scenario';
import {
  deadlineTooSoon,
  emptyRfqDraft,
  pf02RfqDraft,
  useBuyerRfqQuery,
  usePublishRfqMutation,
  useRfqSellerCandidatesQuery,
  useSaveRfqDraftMutation,
  type BuyerRfq,
  type BuyerRfqLine,
} from '@/api/rfq';
import { Notice } from '@/components/feedback/Notice';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import type { WizardStep } from '@/components/wizard/WizardStepper';
import { StateFrame } from '@/patterns/StateFrame';
import { WizardPage } from '@/patterns/WizardPage';

import { rfqErrorCopy } from '../shared';

import { AddFromCatalogDialog, DescriptiveLineDialog, ImportCsvDialog } from './LineDialogs';
import {
  HowItWorks,
  LinesStep,
  ParamsStep,
  SellersStep,
  SummaryAside,
  SummaryStep,
  type WizardDraft,
} from './steps';

export type WizardStepNumber = 1 | 2 | 3 | 4;
const STEP_IDS = ['params', 'lines', 'sellers', 'summary'] as const;

const draftOf = (rfq: BuyerRfq): WizardDraft => ({
  id: rfq.id,
  number: rfq.number,
  deliveryBy: rfq.deliveryBy,
  params: {
    title: rfq.title,
    deadline: rfq.deadline,
    currency: rfq.currency,
    scope: rfq.scope,
    targetPriceVisible: rfq.targetPriceVisible,
    partialQuantities: rfq.partialQuantities,
    substitutesAllowed: rfq.substitutesAllowed,
    awardPerLine: rfq.awardPerLine,
    earlyAward: rfq.earlyAward,
  },
  lines: rfq.lines,
  invitedSellerIds: rfq.invitedSellerIds,
});

/**
 * SCR-114…117 Nowe zapytanie (`/buyer/requests/new?step=1..4`, PF-02 steps 2–7). Loads the server draft
 * (`?draft=`), the PF-02 demo draft (`?scenario=pf02`) or starts empty.
 */
export function RequestWizardScreen({ step, draftId }: { step: WizardStepNumber; draftId?: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  // Only the draft the screen was opened with is loaded; later saves keep the local state.
  const [initialDraftId] = React.useState(draftId);
  const existing = useBuyerRfqQuery(initialDraftId);
  const [scenarioDraft] = React.useState<WizardDraft | null>(() => (!initialDraftId && isScenario('pf02') ? pf02RfqDraft() : null));

  if (initialDraftId && existing.isLoading) return <StateFrame type='loading' loadingPreset='card' loadingCount={2} />;
  if (initialDraftId && existing.isError) return <StateFrame type='error' onRetry={() => void existing.refetch()} />;
  if (initialDraftId && (!existing.data || existing.data.status !== 'DRAFT')) {
    return <StateFrame type='notFound' title={t('buyer.rfq.wizard.draftMissing')} onBack={() => navigate({ to: '/buyer/requests' })} />;
  }
  const initial = existing.data ? draftOf(existing.data) : (scenarioDraft ?? emptyRfqDraft());
  return <Wizard key={initialDraftId ?? 'new'} step={step} initial={initial} startDirty={Boolean(scenarioDraft)} />;
}

function Wizard({ step, initial, startDirty }: { step: WizardStepNumber; initial: WizardDraft; startDirty: boolean }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const save = useSaveRfqDraftMutation();
  const publish = usePublishRfqMutation();
  const sellers = useRfqSellerCandidatesQuery();
  const catalog = useCatalogQuery({});
  // Requested delivery date of a new draft: 11 days ahead (the server keeps it with the draft).
  const [draft, setDraft] = React.useState<WizardDraft>(() => ({ ...initial, deliveryBy: initial.deliveryBy ?? new Date(Date.now() + 11 * 86_400_000).toISOString() }));
  const [dirty, setDirty] = React.useState(startDirty);
  const [submitted, setSubmitted] = React.useState<Partial<Record<WizardStepNumber, boolean>>>({});
  const [editing, setEditing] = React.useState<BuyerRfqLine | null>(null);
  const catalogDialog = useUrlDialog('DLG-110');
  const descriptiveDialog = useUrlDialog('DLG-111');
  const csvDialog = useUrlDialog('DLG-112');

  /** Search of the wizard route: step + draft, keeping the fixture scenario. */
  const wizardSearch = (target: WizardStepNumber, draftId: string | undefined, dialog?: string) => ({
    step: target,
    ...(draftId ? { draft: draftId } : {}),
    ...(dialog ? { dialog } : {}),
    ...(fixtureScenario() ? { scenario: fixtureScenario()! } : {}),
  });

  const change = (patch: Partial<WizardDraft>) => {
    setDraft((d) => ({ ...d, ...patch }));
    setDirty(true);
  };

  const { params, lines } = draft;
  const titleError = !params.title.trim() ? t('buyer.rfq.wizard.params.nameRequired') : undefined;
  const deadlineError = !params.deadline ? t('buyer.rfq.wizard.params.deadlineRequired') : deadlineTooSoon(params.deadline) ? t('buyer.rfq.wizard.params.deadlineTooSoon') : undefined;
  const noInvitations = params.scope === 'INVITED' && draft.invitedSellerIds.length === 0;
  const stepValid: Record<WizardStepNumber, boolean> = { 1: !titleError && !deadlineError, 2: lines.length > 0, 3: !noInvitations, 4: true };

  /** Saves the draft on the server (after every step and on "Zapisz szkic"). */
  const persist = async (): Promise<WizardDraft> => {
    const saved = await save.mutateAsync({ id: draft.id, params: draft.params, lines: draft.lines, invitedSellerIds: draft.invitedSellerIds });
    const next = { ...draft, id: saved.id, number: saved.number, deliveryBy: saved.deliveryBy };
    flushSync(() => {
      setDraft(next);
      setDirty(false);
    });
    return next;
  };

  const goTo = async (target: WizardStepNumber) => {
    if (target > step) {
      setSubmitted((s) => ({ ...s, [step]: true }));
      for (let s = step; s < target; s++) if (!stepValid[s as WizardStepNumber]) return;
    }
    try {
      const saved = dirty || !draft.id ? await persist() : draft;
      await navigate({ to: '/buyer/requests/new', search: wizardSearch(target, saved.id) });
    } catch {
      toast.error(t('buyer.rfq.wizard.saveFailed'));
    }
  };

  const saveDraft = async () => {
    try {
      const saved = await persist();
      await navigate({ to: '/buyer/requests/new', search: wizardSearch(step, saved.id), replace: true });
      toast.success(t('buyer.rfq.wizard.saved'));
    } catch {
      toast.error(t('buyer.rfq.wizard.saveFailed'));
    }
  };

  const publishNow = async () => {
    if (!stepValid[1] || !stepValid[2] || !stepValid[3]) {
      setSubmitted({ 1: true, 2: true, 3: true });
      return goTo(!stepValid[1] ? 1 : !stepValid[2] ? 2 : 3);
    }
    try {
      const saved = dirty || !draft.id ? await persist() : draft;
      const rfq = await publish.mutateAsync(saved.id!);
      toast.success(t('buyer.rfq.wizard.published'));
      await navigate({ to: '/buyer/requests/$requestId', params: { requestId: rfq.number } });
    } catch {
      // The publish error is shown as a banner (X: 403 COMPANY_NOT_VERIFIED).
    }
  };

  const upsertLine = (line: BuyerRfqLine) => {
    const exists = lines.some((l) => l.id === line.id);
    change({ lines: exists ? lines.map((l) => (l.id === line.id ? line : l)) : [...lines, line] });
    toast.success(t(exists ? 'buyer.rfq.lines.updated' : 'buyer.rfq.lines.added'));
  };

  const removeLine = (line: BuyerRfqLine) => {
    const index = lines.findIndex((l) => l.id === line.id);
    change({ lines: lines.filter((l) => l.id !== line.id) });
    toast.undo(t('buyer.rfq.lines.removed'), {
      duration: 6000,
      onUndo: () =>
        setDraft((d) => {
          if (d.lines.some((l) => l.id === line.id)) return d;
          const next = [...d.lines];
          next.splice(Math.min(index, next.length), 0, line);
          return { ...d, lines: next };
        }),
    });
  };

  const openEdit = (line: BuyerRfqLine) => {
    setEditing(line);
    (line.source === 'CATALOG' ? catalogDialog : descriptiveDialog).openDialog();
  };
  const openNew = (dialog: typeof catalogDialog) => {
    setEditing(null);
    dialog.openDialog();
  };

  const toggleInvite = (sellerId: string) =>
    change({ invitedSellerIds: draft.invitedSellerIds.includes(sellerId) ? draft.invitedSellerIds.filter((id) => id !== sellerId) : [...draft.invitedSellerIds, sellerId] });

  const categories = React.useMemo(
    () => [...new Set([...(catalog.data?.items ?? []).map((p) => p.categoryPath.join(' › ')), 'Opakowania › Zabezpieczenia'])],
    [catalog.data],
  );

  const steps: WizardStep[] = STEP_IDS.map((id, i) => {
    const n = (i + 1) as WizardStepNumber;
    const state = n === step ? 'current' : n < step ? (stepValid[n] ? 'done' : 'error') : 'todo';
    return { id, label: t(`buyer.rfq.wizard.steps.${id}`), state };
  });

  const publishError = rfqErrorCopy(t, publish.error);
  const noTarget = lines.filter((l) => !l.targetPrice);
  const notice =
    step === 1 && submitted[1] && deadlineError && params.deadline ? (
      <Notice tone='danger' layout='banner' title={t('buyer.rfq.wizard.params.deadlineBannerTitle')}>
        {t('buyer.rfq.wizard.params.deadlineBannerText')}
      </Notice>
    ) : step === 2 && submitted[2] && !lines.length ? (
      <Notice tone='danger' layout='banner' title={t('buyer.rfq.lines.empty')}>
        {t('buyer.rfq.lines.emptyText')}
      </Notice>
    ) : step === 2 && noTarget.length ? (
      <Notice tone='warning' layout='banner' title={t('buyer.rfq.lines.noTargetTitle')}>
        {t('buyer.rfq.lines.noTargetText')}
      </Notice>
    ) : step === 3 && noInvitations ? (
      <Notice tone='warning' layout='banner' title={t('buyer.rfq.sellers.noInvitationsTitle')}>
        {t('buyer.rfq.sellers.noInvitationsText')}
      </Notice>
    ) : step === 4 && publishError ? (
      <Notice tone='danger' layout='banner' title={publishError.title}>
        {publishError.description}
      </Notice>
    ) : undefined;

  const nextLabels: Record<WizardStepNumber, string> = {
    1: t('buyer.rfq.wizard.next.lines'),
    2: t('buyer.rfq.wizard.next.sellers'),
    3: t('buyer.rfq.wizard.next.summary'),
    4: t('buyer.rfq.wizard.publish'),
  };
  const NextIcon = step === 4 ? Send : ArrowRight;

  return (
    <>
      <WizardPage
        header={{
          eyebrow: <BackLink to='/buyer/requests'>{t('buyer.rfq.list.title')}</BackLink>,
          title: t(step === 4 ? 'buyer.rfq.wizard.summaryTitle' : 'buyer.rfq.wizard.title'),
          subtitle: t(`buyer.rfq.wizard.subtitle.${STEP_IDS[step - 1]}`, { step, total: 4 }),
          actions: (
            <>
              {step === 1 ? (
                <Button variant='ghost' onClick={() => navigate({ to: '/buyer/requests' })}>
                  {t('buyer.rfq.common.cancel')}
                </Button>
              ) : null}
              <Button variant='outline' loading={save.isPending && !publish.isPending} onClick={() => void saveDraft()}>
                <Save aria-hidden />
                {t('buyer.rfq.wizard.saveDraft')}
              </Button>
            </>
          ),
        }}
        steps={steps}
        onStepSelect={(index) => void goTo((index + 1) as WizardStepNumber)}
        notice={notice}
        summary={step === 1 ? <HowItWorks /> : step === 4 ? <SummaryAside draft={draft} /> : undefined}
        footer={{
          onBack: step > 1 ? () => void goTo((step - 1) as WizardStepNumber) : undefined,
          onNext: () => void (step === 4 ? publishNow() : goTo((step + 1) as WizardStepNumber)),
          nextLabel: (
            <>
              <NextIcon aria-hidden />
              {nextLabels[step]}
            </>
          ),
          nextLoading: publish.isPending || (save.isPending && step !== 4),
          sticky: false,
          className: 'border-t-0 bg-transparent px-0',
        }}
        guard={{
          when: dirty && !publish.isPending,
          onSaveDraft: persist,
          context: t('buyer.rfq.wizard.guardContext', { title: params.title || t('buyer.rfq.list.untitled'), step, total: 4 }),
        }}
      >
        {step === 1 ? (
          <ParamsStep
            params={params}
            onChange={(patch) => change({ params: { ...params, ...patch } })}
            errors={submitted[1] ? { title: titleError, deadline: deadlineError } : {}}
          />
        ) : null}
        {step === 2 ? (
          <LinesStep
            draft={draft}
            onAddCatalog={() => openNew(catalogDialog)}
            onAddDescriptive={() => openNew(descriptiveDialog)}
            onImport={csvDialog.openDialog}
            onEdit={openEdit}
            onRemove={removeLine}
          />
        ) : null}
        {step === 3 ? (
          <SellersStep draft={draft} sellers={sellers.data ?? []} loading={sellers.isLoading} error={sellers.isError} onRetry={() => void sellers.refetch()} onToggle={toggleInvite} />
        ) : null}
        {step === 4 ? <SummaryStep draft={draft} /> : null}
      </WizardPage>
      <AddFromCatalogDialog
        open={catalogDialog.open}
        onOpenChange={catalogDialog.onOpenChange}
        line={editing?.source === 'CATALOG' ? editing : null}
        onSubmit={(line) => {
          upsertLine(line);
          catalogDialog.closeDialog();
        }}
        onDescriptive={() => {
          setEditing(null);
          void navigate({ to: '/buyer/requests/new', search: wizardSearch(step, draft.id, 'DLG-111'), replace: true });
        }}
      />
      <DescriptiveLineDialog
        open={descriptiveDialog.open}
        onOpenChange={descriptiveDialog.onOpenChange}
        line={editing?.source === 'DESCRIPTIVE' ? editing : null}
        categories={categories}
        onSubmit={(line) => {
          upsertLine(line);
          descriptiveDialog.closeDialog();
        }}
      />
      <ImportCsvDialog
        open={csvDialog.open}
        onOpenChange={csvDialog.onOpenChange}
        rfqTitle={params.title}
        onImport={(imported) => {
          change({ lines: [...lines, ...imported] });
          toast.success(t('buyer.rfq.csvDialog.imported', { count: imported.length }));
          csvDialog.closeDialog();
        }}
      />
    </>
  );
}
