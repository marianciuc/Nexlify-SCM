import { useNavigate } from '@tanstack/react-router';
import { Check, Lock, Save } from 'lucide-react';
import * as React from 'react';
import { flushSync } from 'react-dom';
import { useTranslation } from 'react-i18next';

import { fixtureScenario } from '@/api/fixture-scenario';
import { isApiError } from '@/api/http';
import {
  DEMO_INPUTS,
  previewDocumentNumber,
  usePostStockDocumentMutation,
  useSaveStockDocumentDraftMutation,
  useStockDocumentQuery,
  type StockDocCost,
  type StockDocFormType,
  type StockDocInput,
  type StockDocLineInput,
  type StockDocument,
} from '@/api/warehouse/documents';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { Notice } from '@/components/feedback/Notice';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { useUnsavedChangesGuard } from '@/components/shell/useUnsavedChangesGuard';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useAuth } from '@/hooks/useAuthContext';
import { DetailPage } from '@/patterns/DetailPage';

import { orderLinkOf, type DocumentOrderLink } from '../../trade/DocumentCounterpartyField';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';
import { useWarehouseOptions } from '../shared/warehouse-options';

import { AdditionalCostDialog } from './AdditionalCostDialog';
import { CorrectionForm } from './CorrectionForm';
import { DOCUMENTS_PATH, NEW_DOCUMENT_PATH, useDocTypeAccess, useDocumentError } from './doc-meta';
import { DocumentLineDialog } from './DocumentLineDialog';
import { DEMO_SCENARIOS, emptyInput, parseDecimal, splitOff } from './form-model';
import { InternalDocumentForm } from './InternalDocumentForm';
import { IssueDocumentForm } from './IssueDocumentForm';
import { PostDocumentDialog } from './PostDocumentDialog';
import { ReceiptForm } from './ReceiptForm';

const INTERNAL_TYPES = ['RW', 'PW', 'MM'] as const;

/** Locale key of the title: WZ (a draft made from a sales order) has its copy in the trade namespace. */
const titleKey = (type: StockDocFormType) =>
  type === 'WZ' ? 'trade.docs.wz.title' : `warehouse.stockDocs.form.title.${type}`;

const DEMO_PZK_DRAFT = 'PZK/SZC1/2026/11/0003';

export interface DocumentFormScreenProps {
  type: StockDocFormType;
  /** Draft to continue (`?draft=`). */
  draftId?: string;
  /** PZK: PZ preselected from the list / detail (`?pz=`). */
  pzId?: string;
}

const fromDocument = (doc: StockDocument, type: StockDocFormType): StockDocInput => ({
  id: doc.id,
  type,
  warehouseCode: doc.warehouseCode,
  targetWarehouseCode: doc.targetWarehouseCode,
  supplierName: doc.supplierName,
  supplierDocNo: doc.supplierDocNo,
  date: doc.date,
  reason: doc.reason,
  transport: doc.transport,
  note: doc.note,
  lines: doc.lines,
  costs: doc.costs,
  costsHidden: doc.costsHidden,
  refDocNo: doc.refDocNo,
  counterpartyId: doc.counterpartyId ?? null,
  correction: doc.correction
    ? { ...doc.correction, amount: signedAmount(doc.correction.amount) }
    : undefined,
});

/** `180.00` → `+180,00` (Figma „Kwota korekty netto”). */
const signedAmount = (amount: string) => {
  const value = parseDecimal(amount);
  return value === null ? amount : `${value > 0 ? '+' : ''}${value.toFixed(2).replace('.', ',')}`;
};

/** Form state → API payload (the correction amount is typed as text). */
const toPayload = (input: StockDocInput): StockDocInput =>
  input.correction
    ? {
        ...input,
        correction: { ...input.correction, amount: (parseDecimal(input.correction.amount) ?? 0).toFixed(2) },
      }
    : input;

/**
 * Entry forms of stock documents on one route: SCR-307 PZ, SCR-308 RW / PW / MM, SCR-309 PZK
 * (`?type=`), with DLG-305 / DLG-306 / DLG-307 addressable through `?dialog=`.
 */
export function DocumentFormScreen({ type, draftId, pzId }: DocumentFormScreenProps) {
  const { t } = useTranslation();
  const scenario = fixtureScenario();
  const demo = scenario !== null && [...DEMO_SCENARIOS, 'issued'].includes(scenario);
  const loadId = draftId ?? (type === 'PZK' && demo ? DEMO_PZK_DRAFT : undefined);
  const draft = useStockDocumentQuery(loadId);
  const { options: warehouses } = useWarehouseOptions();
  const warehousesQuery = useSellerWarehousesQuery();

  const back = (
    <BackLink to={DOCUMENTS_PATH} variant='link'>{t('warehouse.stockDocs.back')}</BackLink>
  );

  if (!loadId && !demo && warehousesQuery.isLoading) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t(titleKey(type)) }}
        state={{ type: 'loading' }}
      >
        {null}
      </DetailPage>
    );
  }

  if (loadId && !draft.data) {
    return (
      <DetailPage
        header={{ eyebrow: back, title: t(titleKey(type)) }}
        state={
          draft.isLoading
            ? { type: 'loading' }
            : draft.isError
              ? { type: 'error', onRetry: () => void draft.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const initial: StockDocInput = draft.data
    ? fromDocument(draft.data, type)
    : demo && type !== 'PZK' && type !== 'WZ'
      ? DEMO_INPUTS[type]
      : {
          ...emptyInput(type),
          // the company's own warehouses, not the demo codes
          ...(warehouses[0] ? { warehouseCode: warehouses[0].code } : {}),
          ...(type === 'MM' && warehouses.length > 0
            ? { targetWarehouseCode: (warehouses[1] ?? warehouses[0])?.code }
            : {}),
          refDocNo: type === 'PZK' ? pzId : undefined,
        };

  return (
    <DocumentForm key={`${type}:${loadId ?? ''}`} initial={initial} orderLink={orderLinkOf(draft.data ?? undefined)} />
  );
}

function DocumentForm({ initial, orderLink }: { initial: StockDocInput; orderLink: DocumentOrderLink | null }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { user } = useAuth();
  const userName = user ? `${user.firstName} ${user.lastName}`.trim() : '';
  const toError = useDocumentError();
  const save = useSaveStockDocumentDraftMutation();
  const post = usePostStockDocumentMutation();
  const lineDialog = useUrlDialog('DLG-305');
  const costDialog = useUrlDialog('DLG-306');
  const postDialog = useUrlDialog('DLG-307');

  const [input, setInput] = React.useState(initial);
  const [dirty, setDirty] = React.useState(false);
  const [lineId, setLineId] = React.useState<string | null>(null);
  /** A batch being split off a line of an order: shown in the line dialog, added to the document on confirm. */
  const [splitLine, setSplitLine] = React.useState<StockDocLineInput | null>(null);
  const [costId, setCostId] = React.useState<string | null>(null);
  const type = input.type;
  const internal = (INTERNAL_TYPES as readonly string[]).includes(type);
  // COMPANY_ADMIN reads documents but the server refuses to save or post them (403); no buttons then
  const allowed = useDocTypeAccess()(type);
  // lines whose price the server did not send (no cost right): saving sends none and the server keeps the stored one
  const hiddenPrices = input.lines.some(l => l.priceHidden);

  const update = (patch: Partial<StockDocInput>) => {
    setInput(prev => ({ ...prev, ...patch }));
    setDirty(true);
    post.reset();
  };
  const upsertLine = (line: StockDocLineInput) =>
    update({
      lines: input.lines.some(l => l.id === line.id)
        ? input.lines.map(l => (l.id === line.id ? line : l))
        : [...input.lines, line],
    });
  const upsertCost = (cost: StockDocCost) =>
    update({
      costs: input.costs.some(c => c.id === cost.id)
        ? input.costs.map(c => (c.id === cost.id ? cost : c))
        : [...input.costs, cost],
    });

  const saveDraft = async () => {
    const stored = await save.mutateAsync({ input: toPayload(input), user: userName });
    setInput(prev => ({ ...prev, id: stored.id }));
    setDirty(false);
    toast.success(t('warehouse.stockDocs.form.draftSaved', { type }));
  };
  const guard = useUnsavedChangesGuard({
    when: dirty,
    onSaveDraft: saveDraft,
    context: t(titleKey(type)),
  });

  const posted = React.useRef(false);
  const confirmPost = async () => {
    let doc: StockDocument;
    try {
      doc = await post.mutateAsync({ input: toPayload(input), user: userName });
    } catch (cause) {
      // 409 stays in the dialog (DLG-307 X1); row / period errors close it and show the page banner.
      if (isApiError(cause) && cause.code === 'DOCUMENT_ALREADY_POSTED') throw cause;
      return;
    }
    posted.current = true;
    flushSync(() => setDirty(false));
    toast.success(t('warehouse.stockDocs.post.done', { number: doc.number }));
    await navigate({ to: '/supplier/inventory/documents/$docId', params: { docId: doc.id } });
  };

  // A failed "Zapisz szkic" (the server checks the order on every save) gets the same banner as a failed posting.
  const error = toError(post.error ?? save.error);
  const banner = error && error.code !== 'DOCUMENT_ALREADY_POSTED' ? error : null;
  const batchCount = new Set(input.lines.map(l => l.batchNo)).size;

  const lines = {
    lines: input.lines,
    errorRow: banner?.row,
    onAdd: () => {
      setLineId(null);
      setSplitLine(null);
      lineDialog.openDialog();
    },
    onEdit: (id: string) => {
      setLineId(id);
      setSplitLine(null);
      lineDialog.openDialog();
    },
    onRemove: (id: string) => update({ lines: input.lines.filter(l => l.id !== id) }),
    // "Dodaj partię": another batch for the same line of the order. The new line is the old one without batch and
    // quantity and with the SAME `orderLineId` (kept when the dialog confirms and sent when the document is saved).
    onSplit: (id: string) => {
      const source = input.lines.find(l => l.id === id);
      if (!source?.orderLineId) return;
      setLineId(null);
      setSplitLine(splitOff(source));
      lineDialog.openDialog();
    },
  };

  return (
    <>
      <DetailPage
        header={{
          title: t(titleKey(type)),
          status: internal ? undefined : <StatusChip machine='warehouseDocument' status='DRAFT' size='md' />,
          subtitle:
            type === 'PZK'
              ? input.refDocNo
                ? [t('warehouse.stockDocs.pzk.subtitle', { number: input.refDocNo }), input.note]
                    .filter(Boolean)
                    .join(' · ')
                : t('warehouse.stockDocs.pzk.subtitleEmpty')
              : type === 'WZ'
                ? t('trade.docs.wz.subtitle')
                : t(`warehouse.stockDocs.form.subtitle.${internal ? 'internal' : 'PZ'}`),
          actions: allowed ? (
            <>
              <Button
                variant='outline'
                onClick={() => void saveDraft().catch(() => undefined)}
                loading={save.isPending}
              >
                <Save aria-hidden />
                {t('warehouse.stockDocs.form.saveDraft')}
              </Button>
              <Button onClick={postDialog.openDialog}>
                {internal ? <Check aria-hidden /> : <Lock aria-hidden />}
                {t(`warehouse.stockDocs.form.${type === 'PZK' ? 'postCorrection' : 'post'}`)}
              </Button>
            </>
          ) : undefined,
        }}
        above={
          <>
            {!allowed ? (
              <Notice tone='warning' layout='banner' title={t('warehouse.stockDocs.form.noAccess.title')}>
                {t('warehouse.stockDocs.form.noAccess.text', { type })}
              </Notice>
            ) : hiddenPrices ? (
              <Notice tone='info' layout='banner' title={t('warehouse.stockDocs.form.hiddenPrices.title')}>
                {t('warehouse.stockDocs.form.hiddenPrices.text')}
              </Notice>
            ) : null}
            <OperationErrorBanner error={banner} />
          </>
        }
        tabs={
          internal ? (
            <Tabs
              value={type}
              onValueChange={next =>
                void navigate({ to: NEW_DOCUMENT_PATH, search: { type: next as StockDocFormType }, replace: true })
              }
            >
              <TabsList variant='line'>
                {INTERNAL_TYPES.map(value => (
                  <TabsTrigger key={value} value={value}>
                    {t(`warehouse.stockDocs.form.tabs.${value}`)}
                  </TabsTrigger>
                ))}
              </TabsList>
            </Tabs>
          ) : undefined
        }
      >
        {type === 'PZ' ? (
          <ReceiptForm
            input={input}
            update={update}
            lines={lines}
            orderLink={orderLink}
            canWrite={allowed}
            onAddCost={() => {
              setCostId(null);
              costDialog.openDialog();
            }}
            onEditCost={id => {
              setCostId(id);
              costDialog.openDialog();
            }}
            onRemoveCost={id => update({ costs: input.costs.filter(c => c.id !== id) })}
          />
        ) : type === 'PZK' ? (
          <CorrectionForm input={input} update={update} />
        ) : type === 'WZ' ? (
          <IssueDocumentForm input={input} update={update} lines={lines} orderLink={orderLink} canWrite={allowed} />
        ) : (
          <InternalDocumentForm input={input} update={update} lines={lines} />
        )}
      </DetailPage>
      {type !== 'PZK' ? (
        <DocumentLineDialog
          open={lineDialog.open}
          onOpenChange={lineDialog.onOpenChange}
          docType={type}
          warehouseCode={input.warehouseCode}
          date={input.date}
          line={input.lines.find(l => l.id === lineId) ?? splitLine}
          takenBatchNos={input.lines.map(l => l.batchNo)}
          onSubmit={line => {
            upsertLine(line);
            setSplitLine(null);
            toast.success(t('warehouse.stockDocs.line.added'));
          }}
        />
      ) : null}
      {type === 'PZ' ? (
        <AdditionalCostDialog
          open={costDialog.open}
          onOpenChange={costDialog.onOpenChange}
          cost={input.costs.find(c => c.id === costId) ?? null}
          lines={input.lines}
          onSubmit={cost => {
            upsertCost(cost);
            toast.success(t('warehouse.stockDocs.cost.added'));
          }}
        />
      ) : null}
      <PostDocumentDialog
        open={postDialog.open}
        onOpenChange={open => {
          // After a successful post the screen is already navigating to SCR-310.
          if (!posted.current) postDialog.onOpenChange(open);
        }}
        docType={type}
        number={previewDocumentNumber(input)}
        batchCount={batchCount}
        onConfirm={confirmPost}
        error={error?.code === 'DOCUMENT_ALREADY_POSTED' ? error : null}
      />
      {guard.dialog}
    </>
  );
}
