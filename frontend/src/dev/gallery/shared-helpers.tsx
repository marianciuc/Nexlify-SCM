/* Dev gallery — Phase 5a: helpers promoted from feature folders (one implementation each). */
import { Lock, Package, Truck } from 'lucide-react';
import * as React from 'react';

import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { IconList, IconListItem } from '@/components/data/IconList';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { CountedTextarea } from '@/components/forms/CountedTextarea';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';

function SharedHelpersGallery() {
  const [facets, setFacets] = React.useState<string[]>(['new']);
  const [view, setView] = React.useState('all');
  const [note, setNote] = React.useState('Dostawa do magazynu SZC1 w godzinach 7–15.');
  return (
    <div className='grid gap-6'>
      <Section title='BackLink (text · ghost · link)'>
        <div className='flex flex-wrap gap-6'>
          <BackLink to='/dev/components'>Zapytania dla mnie</BackLink>
          <BackLink to='/dev/components' variant='ghost'>
            Spory
          </BackLink>
          <BackLink to='/dev/components' variant='link'>
            Faktury
          </BackLink>
        </div>
      </Section>
      <Section title='Notice · InfoNote'>
        <div className='grid gap-3'>
          <Notice
            tone='warning'
            title='Zamówienie wstrzymane (ryzyko)'
            description='Decyzja zespołu finansowego do 24 h.'
          />
          <Notice
            tone='info'
            layout='banner'
            title='Wycena transportu zmieniła się'
            action={
              <Button size='sm' variant='outline'>
                Przelicz
              </Button>
            }
          />
          <InfoNote icon={Lock}>
            Zatwierdzonego dokumentu nie można edytować — tylko storno.
          </InfoNote>
        </div>
      </Section>
      <Section title='KeyValueList (default · flush · card)'>
        <div className='grid gap-4 sm:grid-cols-3'>
          <KeyValueList
            items={[
              { label: 'Towar', value: '2 885,12 zł' },
              { label: 'Dostawa', value: '180,00 zł' },
            ]}
          />
          <KeyValueList
            density='flush'
            items={[
              { label: 'Netto', value: '3 065,12 zł' },
              { label: 'Razem', value: '3 770,10 zł', total: true, separated: true },
            ]}
          />
          <KeyValueList
            variant='card'
            items={[{ key: 'doc', label: 'Dokument', value: 'DST/2026/11/0087', mono: true }]}
          />
        </div>
      </Section>
      <Section title='FacetFilter · ChoiceMenu · CountedTextarea'>
        <div className='flex flex-wrap items-start gap-3'>
          <FacetFilter
            label='Etap'
            options={[
              { value: 'new', label: 'Nowe' },
              { value: 'toPick', label: 'Do kompletacji' },
            ]}
            selected={facets}
            onChange={setFacets}
          />
          <ChoiceMenu
            trigger={
              <Button variant='ghost' size='sm'>
                Widok: {view}
              </Button>
            }
            options={[
              { value: 'all', label: 'Wszystkie' },
              { value: 'mine', label: 'Moje' },
            ]}
            value={view}
            onChange={setView}
          />
          <div className='w-72'>
            <CountedTextarea maxLength={500} value={note} onChange={e => setNote(e.target.value)} />
          </div>
        </div>
      </Section>
      <Section title='IconList · screen status sets'>
        <IconList label='Dokumenty'>
          <IconListItem
            icon={Package}
            title='WZ/SZC1/2026/11/0301'
            caption='Wydanie zewnętrzne'
            trailing={<StatusChip machine='loadingDocument' status='READY' />}
          />
          <IconListItem
            icon={Truck}
            title='TR-0412'
            caption='Kurs · ZS 4521K'
            trailing={<StatusChip machine='vehicle' status='ON_ROUTE' />}
          />
        </IconList>
      </Section>
    </div>
  );
}

export default { title: 'Shared helpers (Phase 5a)', Component: SharedHelpersGallery };
