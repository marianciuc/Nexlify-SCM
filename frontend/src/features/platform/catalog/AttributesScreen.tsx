import { createColumnHelper } from '@tanstack/react-table';
import { Check, Layers, Pencil, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useCatalogAdminCategoriesQuery,
  useCategoryAttributeCountsQuery,
  useCategoryAttributesQuery,
} from '@/api/platform/catalog-admin-queries';
import type { CategoryAttribute } from '@/api/platform/catalog-admin-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { IconList, IconListItem } from '@/components/data/IconList';
import { EmptyState } from '@/components/feedback/EmptyState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { EMPTY_VALUE, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns';


import { AttributeDialog } from './AttributeDialog';
import { RequirementChip } from './common';

export interface AttributesSearch {
  category?: string;
  /** Attribute being edited in DLG-705 (absent = new attribute). */
  attribute?: string;
  dialog?: string;
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseAttributesSearch = (s: Record<string, unknown>): AttributesSearch => ({
  category: str(s.category),
  attribute: str(s.attribute),
  dialog: str(s.dialog),
});

const column = createColumnHelper<CategoryAttribute>();

/** SCR-705 Atrybuty kategorii (Figma 110:8295): category list + own attributes; DLG-705 add / edit. */
export function AttributesScreen({ search, onSearch }: { search: AttributesSearch; onSearch: (patch: Partial<AttributesSearch>) => void }) {
  const { t } = useTranslation();
  const categoriesQuery = useCatalogAdminCategoriesQuery();
  const countsQuery = useCategoryAttributeCountsQuery();
  const categories = React.useMemo(() => categoriesQuery.data ?? [], [categoriesQuery.data]);
  const category = categories.find((c) => c.id === search.category) ?? categories[0];
  const attributesQuery = useCategoryAttributesQuery(category?.id ?? '');
  const attributes = React.useMemo(() => attributesQuery.data ?? [], [attributesQuery.data]);
  const dialog = useUrlDialog('DLG-705');
  const editing = search.attribute ? attributes.find((a) => a.id === search.attribute) : undefined;

  const openDialog = React.useCallback(
    (attribute?: CategoryAttribute) => onSearch({ dialog: 'DLG-705', attribute: attribute?.id }),
    [onSearch]
  );

  const columns: DataTableColumn<CategoryAttribute>[] = React.useMemo(
    () => [
      column.accessor('name', {
        header: t('admin.catalogAdmin.attributes.columns.name'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('type', {
        header: t('admin.catalogAdmin.attributes.columns.type'),
        cell: (info) => <TextCell>{t(`admin.catalogAdmin.attributeTypes.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '160px', mobile: 'subtitle' },
      }),
      column.accessor('unit', {
        header: t('admin.catalogAdmin.attributes.columns.unit'),
        cell: (info) => <TextCell>{info.getValue() ?? EMPTY_VALUE}</TextCell>,
        enableSorting: false,
        meta: { width: '100px' },
      }),
      column.accessor('required', {
        header: t('admin.catalogAdmin.attributes.columns.required'),
        cell: (info) => <RequirementChip required={info.getValue()} />,
        enableSorting: false,
        meta: { type: 'status', width: '140px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell actions={[{ label: t('admin.catalogAdmin.attributes.edit'), icon: Pencil, onSelect: () => openDialog(info.row.original) }]} />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openDialog, t]
  );

  return (
    <>
      <DetailPage
        header={{
          title: t('admin.catalogAdmin.attributes.title'),
          subtitle: t('admin.catalogAdmin.attributes.subtitle'),
          actions: (
            <Button disabled={!category} onClick={() => openDialog()}>
              <Plus aria-hidden />
              {t('admin.catalogAdmin.attributes.add')}
            </Button>
          ),
        }}
        state={
          categoriesQuery.isError
            ? { type: 'error', title: t('admin.catalogAdmin.attributes.loadError'), onRetry: () => void categoriesQuery.refetch() }
            : null
        }
      >
        <div className='grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-[320px_minmax(0,1fr)]'>
          <Section title={t('admin.catalogAdmin.attributes.categories')}>
            {categoriesQuery.isLoading ? (
              <LoadingState preset='row' count={4} />
            ) : (
              <IconList label={t('admin.catalogAdmin.attributes.categories')}>
                {categories.map((c) => {
                  const selected = c.id === category?.id;
                  return (
                    <IconListItem
                      key={c.id}
                      icon={Layers}
                      title={c.name}
                      description={t('admin.catalogAdmin.attributes.categoryMeta', {
                        attributes: formatNumber(c.inheritedAttributes + (countsQuery.data?.[c.id] ?? 0)),
                        products: formatNumber(c.productCount),
                      })}
                      trailing={selected ? <StatusChip tone='info' icon={Check} label={t('admin.catalogAdmin.attributes.selected')} /> : undefined}
                      link={{ to: '/admin/catalog/attributes', search: { category: c.id }, replace: true }}
                    />
                  );
                })}
              </IconList>
            )}
          </Section>
          <Section
            title={category ? t('admin.catalogAdmin.attributes.ownTitle', { category: category.name }) : t('admin.catalogAdmin.attributes.ownTitleEmpty')}
            flush
          >
            <DataTable
              variant='plain'
              label={t('admin.catalogAdmin.attributes.tableLabel')}
              columns={columns}
              data={attributes}
              getRowId={(a) => a.id}
              loading={categoriesQuery.isLoading || attributesQuery.isLoading}
              error={attributesQuery.isError ? { title: t('admin.catalogAdmin.attributes.loadError'), onRetry: () => void attributesQuery.refetch() } : null}
              onRowClick={openDialog}
              empty={
                <EmptyState
                  size='inline'
                  title={t('admin.catalogAdmin.attributes.empty.title')}
                  description={t('admin.catalogAdmin.attributes.empty.description')}
                  actions={
                    <Button variant='outline' size='sm' onClick={() => openDialog()}>
                      <Plus aria-hidden />
                      {t('admin.catalogAdmin.attributes.add')}
                    </Button>
                  }
                />
              }
            />
          </Section>
        </div>
      </DetailPage>
      {category ? (
        <AttributeDialog
          category={category}
          attribute={editing}
          open={dialog.open}
          onOpenChange={(open) => (open ? dialog.onOpenChange(true) : onSearch({ dialog: undefined, attribute: undefined }))}
        />
      ) : null}
    </>
  );
}
