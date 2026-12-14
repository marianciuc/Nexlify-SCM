import { Check, CircleAlert, Package, Wand2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  classifyScan,
  findStop,
  useDriverTripQuery,
  useScanHuMutation,
  type DriverScanResult,
  type DriverStop,
  type DriverTrip,
} from '@/api/driver';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ScannerView } from '@/components/domain/driver';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { MobilePage } from '@/patterns/MobileShell';

import { DriverListCard } from '../components/DriverListCard';
import { DriverStateScreen } from '../components/DriverStateScreen';
import { useDriverFormat } from '../format';
import { useDriverBanner, useDriverNav } from '../hooks';

/** SCR-503 Skaner HU (Figma 91:31980): camera, N of M, last result; X1–X3 = HU_UNKNOWN / HU_WRONG_STOP / HU_LOCKED. */
export function ScanScreen({ stopId }: { stopId: string }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const query = useDriverTripQuery();
  const stop = findStop(query.data, stopId);
  if (!query.data || !stop)
    return <DriverStateScreen query={query} title={t('driver.scanner.title')} onBack={nav.today} />;
  return <ScanContent trip={query.data} stop={stop} />;
}

function ScanContent({ trip, stop }: { trip: DriverTrip; stop: DriverStop }) {
  const { t } = useTranslation();
  const nav = useDriverNav();
  const fmt = useDriverFormat();
  const banner = useDriverBanner();
  const scan = useScanHuMutation();
  const [result, setResult] = React.useState<DriverScanResult | null>(null);
  const [recent, setRecent] = React.useState<string[]>([]);

  const total = stop.units.length;
  const scanned = stop.units.filter(u => u.scanned).length;
  const place = stop.site ?? stop.name;
  const back = () => nav.stop(stop.id, stop.type);

  const onCode = (sscc: string) =>
    scan.mutate(
      { stopId: stop.id, sscc },
      {
        onSuccess: res => {
          setResult(res);
          if (res.ok) setRecent(prev => [sscc, ...prev.filter(c => c !== sscc)]);
        },
      }
    );
  /** Business check for the ScannerView result pill; rejected codes are still recorded (foreign rows). */
  const validate = (sscc: string) => {
    const res = classifyScan(trip, stop.id, sscc);
    if (res.ok) return null;
    onCode(sscc);
    return t(`driver.scanner.errors.${res.code}.title`);
  };

  const nextPending = stop.units.find(u => !u.scanned && !u.locked);
  const order = (sscc: string) => {
    const i = recent.indexOf(sscc);
    return i === -1 ? Number.MAX_SAFE_INTEGER : i;
  };
  const scannedUnits = stop.units
    .filter(u => u.scanned)
    .sort((a, b) => order(a.sscc) - order(b.sscc));
  const error = result && !result.ok ? result : null;

  return (
    <MobilePage
      title={t('driver.scanner.title')}
      subtitle={t(
        stop.type === 'pickup'
          ? 'driver.scanner.subtitlePickup'
          : 'driver.scanner.subtitleDelivery',
        { place, scanned, total }
      )}
      onBack={back}
      banner={banner}
      bottomAction={
        <Button size='lg' className='h-12' onClick={back}>
          <Check aria-hidden />
          {t('driver.scanner.done')}
        </Button>
      }
    >
      {error ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle>{t(`driver.scanner.errors.${error.code}.title`)}</AlertTitle>
          <AlertDescription>
            {t(`driver.scanner.errors.${error.code}.body`, {
              trip: trip.number,
              stop: error.stop,
              code: error.sscc,
            })}
          </AlertDescription>
        </Alert>
      ) : null}
      <ScannerView onDetected={onCode} validate={validate} />
      {fixturesEnabled() && nextPending ? (
        <Button
          variant='ghost'
          size='lg'
          className='h-12 self-start'
          onClick={() => onCode(nextPending.sscc)}
        >
          <Wand2 aria-hidden />
          {t('driver.scanner.demoScan')}
        </Button>
      ) : null}
      <div className='flex flex-col gap-1.5'>
        <div className='flex items-center justify-between'>
          <span className='type-caption text-muted-foreground'>
            {t('driver.scanner.progressLabel')}
          </span>
          <span className='type-caption-strong text-foreground'>
            {t('driver.scanner.progressValue', { scanned, total })}
          </span>
        </div>
        <Progress
          value={total ? (scanned / total) * 100 : 0}
          aria-label={t('driver.scanner.progressLabel')}
          className='h-1.5 bg-muted'
        />
      </div>
      {scannedUnits.length ? (
        <DriverListCard
          label={t('driver.scanner.recent')}
          items={scannedUnits.map(u => ({
            id: u.sscc,
            icon: Package,
            title: t('driver.scanner.unitTitle', { label: u.label, stop: u.forStop }),
            detail: `${u.sscc} · ${fmt.weight(u.weightKg)}`,
            aside: <StatusChip tone='success' icon={Check} label={t('driver.scanner.ok')} />,
          }))}
        />
      ) : (
        <p className='type-body text-muted-foreground'>{t('driver.scanner.none')}</p>
      )}
    </MobilePage>
  );
}
