/* Dev gallery — Phase 2: page patterns (PAT-02…09), shell components and the 00 · Auth & Shell overlays. */
import { createColumnHelper } from '@tanstack/react-table';
import { Banknote, Clock, Download, Package, Phone, Plus, Check, Percent, ShieldCheck, Truck } from 'lucide-react';
import * as React from 'react';

import type { AppNotification } from '@/api/notifications';
import { ChartCard } from '@/components/charts/ChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { KpiCard } from '@/components/data/KpiCard';
import { Section } from '@/components/layout/Section';
import { MobileBottomBar } from '@/components/navigation/MobileBottomBar';
import { MobileHeader } from '@/components/navigation/MobileHeader';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { CompanyStatusBanner } from '@/components/shell/CompanyStatusBanner';
import { NotificationItem } from '@/components/shell/NotificationItem';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { SessionExpiryDialog } from '@/components/shell/SessionExpiryDialog';
import { StatusChecklist } from '@/components/shell/StatusChecklist';
import { UnsavedChangesDialog } from '@/components/shell/UnsavedChangesDialog';
import { WorkspaceCard } from '@/components/shell/WorkspaceCard';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { WORKSPACE_ORDER } from '@/lib/access';
import { formatDate, formatMoney } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';
import { DetailPage } from '@/patterns/DetailPage';
import { ListPage } from '@/patterns/ListPage';
import { SettingsPage } from '@/patterns/SettingsPage';
import { StateFrame, type StateFrameType } from '@/patterns/StateFrame';

// ------------------------------------------------------------------------------------------- demo data

interface Order {
  id: string;
  seller: string;
  date: string;
  net: string;
}

const ORDERS: Order[] = [
  { id: 'ZAM/2026/11/0142', seller: 'ChemPol S.A.', date: '2026-11-18', net: '12480.00' },
  { id: 'ZAM/2026/11/0141', seller: 'Hurtownia Bracia Nowak', date: '2026-11-18', net: '4210.50' },
  { id: 'ZAM/2026/11/0139', seller: 'Delikatesy Centrum', date: '2026-11-17', net: '2980.00' },
];

const helper = createColumnHelper<Order>();
const COLUMNS: DataTableColumn<Order>[] = [
  helper.accessor('id', { header: 'Numer', meta: { type: 'mono', mobile: 'title' } }),
  helper.accessor('seller', { header: 'Sprzedawca', meta: { mobile: 'subtitle' } }),
  helper.accessor('date', { header: 'Data złożenia', cell: (c) => formatDate(c.getValue()) }),
  helper.accessor('net', { header: 'Kwota netto', cell: (c) => formatMoney(c.getValue()), meta: { type: 'number', mobile: 'trailing' } }),
];

const ago = (m: number) => new Date(Date.now() - m * 60_000).toISOString();
const NOTIFICATIONS: AppNotification[] = [
  { id: 'n1', title: 'Zamówienie ZAM/2026/11/0142 wysłane', message: '', type: 'ORDER', timestamp: ago(2), read: false, source: 'Zakupy' },
  { id: 'n2', title: 'Płatność za FV/2026/11/1024 po terminie', message: '', type: 'PAYMENT', timestamp: ago(2), read: false, source: 'Finanse' },
  { id: 'n3', title: 'Zamówienie wstrzymane do weryfikacji ryzyka', message: '', type: 'ALERT', timestamp: ago(2), read: true, source: 'Platforma' },
];

function Frame({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <figure className='flex min-w-0 flex-col gap-2'>
      <figcaption className='type-caption-strong text-muted-foreground'>{label}</figcaption>
      <div className='min-w-0 rounded-lg border border-dashed border-border bg-background p-4'>{children}</div>
    </figure>
  );
}

function OverlayDemos() {
  const [open, setOpen] = React.useState<string | null>(null);
  const close = (next: boolean) => !next && setOpen(null);
  return (
    <div className='flex flex-wrap gap-2'>
      <Button variant='outline' onClick={() => setOpen('dlg001')}>DLG-001 Sesja</Button>
      <Button variant='outline' onClick={() => setOpen('dlg010')}>DLG-010 PDF</Button>
      <Button variant='outline' onClick={() => setOpen('dlg010l')}>DLG-010 · L1</Button>
      <Button variant='outline' onClick={() => setOpen('dlg010x')}>DLG-010 · X1</Button>
      <Button variant='outline' onClick={() => setOpen('dlg011')}>DLG-011 Potwierdzenie</Button>
      <Button variant='outline' onClick={() => setOpen('dlg012')}>DLG-012 Niezapisane zmiany</Button>
      <Button variant='outline' onClick={() => toast.success('Skopiowano identyfikator')}>Toast</Button>

      <SessionExpiryDialog open={open === 'dlg001'} secondsLeft={112} totalSeconds={300} onExtend={() => setOpen(null)} onLogout={() => setOpen(null)} />
      {(['dlg010', 'dlg010l', 'dlg010x'] as const).map((id) => (
        <PdfViewerDialog
          key={id}
          open={open === id}
          onOpenChange={close}
          documentNumber='FV/2026/11/00127'
          documentType='Faktura VAT'
          date='18.11.2026'
          loading={id === 'dlg010l'}
          error={id === 'dlg010x' ? { correlationId: 'c7f2-91ab' } : null}
          onDownload={() => undefined}
        >
          <p className='type-heading-3'>Faktura VAT FV/2026/11/00127</p>
          <p className='type-body text-muted-foreground'>ChemPol S.A. → Hurtownia Bracia Nowak sp. j. · Do zapłaty {formatMoney('14145.00')}</p>
        </PdfViewerDialog>
      ))}
      <ConfirmDialog
        open={open === 'dlg011'}
        onOpenChange={close}
        type='destructive'
        title='Zakończyć umowę cenową?'
        description='Kupujący dostanie powiadomienie. Nową umowę trzeba będzie zawrzeć od początku.'
        confirmLabel='Zakończ umowę'
        cancelLabel='Nie kończ'
        onConfirm={() => undefined}
      />
      <UnsavedChangesDialog
        open={open === 'dlg012'}
        context='Zapytanie „Opakowania na grudzień 2026” · krok 1 z 3'
        onStay={() => setOpen(null)}
        onDiscard={() => setOpen(null)}
        onSaveDraft={() => setOpen(null)}
      />
    </div>
  );
}

function PatternsGallery() {
  const [page, setPage] = React.useState(1);
  return (
    <div className='flex flex-col gap-10'>
      <Frame label='PAT-02 ListPage'>
        <ListPage<Order>
          header={{ title: 'Zamówienia', subtitle: 'Wszystkie zamówienia Twojej firmy u sprzedawców platformy.', actions: <Button><Plus aria-hidden />Nowe zamówienie</Button> }}
          filters={{ search: { value: '', onChange: () => undefined, placeholder: 'Szukaj' } }}
          table={{ label: 'Zamówienia', columns: COLUMNS, data: ORDERS, getRowId: (r) => r.id }}
          pagination={{ page, pageSize: 20, total: 248, onPageChange: setPage, itemLabel: 'zamówień' }}
        />
      </Frame>

      <Frame label='PAT-03 DetailPage'>
        <DetailPage
          header={{ title: 'ZAM/2026/11/0142', monoTitle: true, onBack: () => undefined, status: <StatusChip tone='warning' icon={Clock} label='Oczekuje na płatność' size='md' />, meta: ['Hurtownia Bracia Nowak', 'Złożone 18.11.2026, 09:42'] }}
          aside={<Section title='Płatność'>Termin 20.11.2026, 09:42</Section>}
        >
          <Section title='Pozycje (3)'>Folia stretch 23 µm · Taśma pakowa · Karton klapowy</Section>
        </DetailPage>
      </Frame>

      <Frame label='PAT-05 DashboardPage'>
        <DashboardPage
          header={{ title: 'Dzień dobry, Anna', subtitle: 'Środa, 18 listopada · 5 zamówień czeka na potwierdzenie' }}
          kpiLabel='Wskaźniki'
          kpis={
            <>
              <KpiCard label='Przychód (30 dni)' value={formatMoney('1248300', { trimZeros: true })} icon={Banknote} delta={{ value: '+12,4 %', direction: 'up' }} />
              <KpiCard label='Zamówienia' value='418' icon={Package} delta={{ value: '+8,1 %', direction: 'up' }} />
              <KpiCard label='Realizacja na czas' value='86,4 %' icon={Truck} delta={{ value: '−3,1 p.p.', direction: 'down' }} />
              <KpiCard label='Średnia marża' value='12,8 %' icon={Percent} delta={{ value: '+0,6 p.p.', direction: 'up' }} />
            </>
          }
          charts={
            <>
              <ChartCard title='Wartość zamówień' description='Ostatnie 6 miesięcy · netto'>
                <div className='h-40' />
              </ChartCard>
              <ChartCard title='Udział kategorii' description='Ostatnie 6 miesięcy · netto'>
                <div className='h-40' />
              </ChartCard>
            </>
          }
        />
      </Frame>

      <Frame label='PAT-06 SettingsPage'>
        <SettingsPage
          header={{ title: 'Ustawienia firmy', subtitle: 'Hurtownia Bracia Nowak sp. j. · NIP 779-243-34-21' }}
          nav={[
            { id: 'profile', label: 'Profil firmy', onSelect: () => undefined },
            { id: 'notifications', label: 'Powiadomienia', onSelect: () => undefined },
            { id: 'billing', label: 'Fakturowanie', onSelect: () => undefined },
          ]}
          activeId='notifications'
          navLabel='Ustawienia'
          footer={<><Button variant='ghost'>Anuluj</Button><Button>Zapisz zmiany</Button></>}
        >
          <Section title='Kanały powiadomień'>E-mail · SMS · Webhook (ERP)</Section>
        </SettingsPage>
      </Frame>

      <Frame label='PAT-09 StateFrame'>
        <div className='grid gap-4 md:grid-cols-2'>
          {(['loading', 'empty', 'error', 'noPermission', 'offline', 'notFound'] as StateFrameType[]).map((type) => (
            <div key={type} className='rounded-md border border-border'>
              <StateFrame type={type} size='section' correlationId='7f3c9a2e-41b8' onRetry={() => undefined} onBack={() => undefined} loadingCount={3} />
            </div>
          ))}
        </div>
      </Frame>

      <Frame label='PAT-08 MobileHeader + MobileBottomBar (Single / Split)'>
        <div className='mx-auto flex w-[390px] max-w-full flex-col gap-4'>
          <MobileHeader title='Kurs TR-0412' subtitle='Przystanek 3 z 9 · 11:40' onBack={() => undefined} actions={<span />} className='static' />
          <MobileHeader title='Kurs TR-0412' subtitle='Przystanek 3 z 9 · 11:40' onBack={() => undefined} offline actions={<span />} className='static' />
          <MobileBottomBar className='static'>
            <Button size='lg' className='h-12'>Rozpocznij trasę</Button>
          </MobileBottomBar>
          <MobileBottomBar className='static' secondary={<Button variant='outline' size='icon-lg' aria-label='Zadzwoń'><Phone aria-hidden /></Button>}>
            <Button size='lg' className='h-12'><Check aria-hidden />Potwierdź doręczenie</Button>
          </MobileBottomBar>
        </div>
      </Frame>

      <Frame label='Shell: CompanyStatusBanner (SCR-009 S1–S3)'>
        <div className='flex flex-col gap-3'>
          <CompanyStatusBanner status='NOT_VERIFIED' verificationHref='/company/verification' />
          <CompanyStatusBanner status='PENDING' />
          <CompanyStatusBanner status='REVERIFICATION_DUE' reverificationDueAt={new Date(Date.now() + 7 * 86_400_000).toISOString()} verificationHref='/company/verification' />
          <CompanyStatusBanner status='BLOCKED' />
        </div>
      </Frame>

      <Frame label='NotificationItem (22:3500) · WorkspaceCard (22:3634)'>
        <div className='grid gap-6 lg:grid-cols-[400px_1fr]'>
          <ul className='flex flex-col gap-2'>
            {NOTIFICATIONS.map((n) => (
              <li key={n.id}>
                <NotificationItem notification={n} className='rounded-md' />
              </li>
            ))}
          </ul>
          <div className='grid gap-4 sm:grid-cols-2 xl:grid-cols-3'>
            {WORKSPACE_ORDER.map((ws) => (
              <WorkspaceCard key={ws} workspace={ws} to='/dev/components' />
            ))}
            <WorkspaceCard workspace='supplier' disabledReason='Wymaga zdolności SELL w profilu firmy' />
          </div>
        </div>
      </Frame>

      <Frame label='StatusChecklist (SCR-004 / SCR-006 / SCR-008)'>
        <div className='grid gap-6 md:grid-cols-2'>
          <StatusChecklist
            items={[
              { id: 'a', icon: ShieldCheck, label: 'Sprawdzenie parametru state', state: 'ok' },
              { id: 'b', icon: Download, label: 'Wymiana kodu na token', state: 'running' },
              { id: 'c', icon: Package, label: 'Pobranie profilu i ról', state: 'todo' },
            ]}
          />
          <StatusChecklist variant='inset' title='Co dalej' items={[{ id: 'x', icon: Check, label: 'Co najmniej 12 znaków', state: 'ok' }]} />
        </div>
      </Frame>

      <Frame label='Overlays: DLG-001, DLG-010 (L1/X1), DLG-011, DLG-012, toast'>
        <OverlayDemos />
      </Frame>
    </div>
  );
}

export default { title: 'Patterns & shell (Phase 2)', Component: PatternsGallery };
