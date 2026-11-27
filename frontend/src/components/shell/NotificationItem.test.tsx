import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import type { AppNotification } from '@/api/notifications';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { NotificationItem } from './NotificationItem';

beforeAll(async () => {
  await initTestI18n('en');
});
afterEach(cleanup);

const base: AppNotification = {
  id: 'n-1',
  title: 'Низкий остаток: FS-23-500',
  message: 'Доступно: 4 шт.',
  type: 'STOCK',
  timestamp: '2026-11-27T10:00:00Z',
  read: false,
  source: 'Склад',
};

describe('NotificationItem (edition-2 notification types)', () => {
  it.each([
    ['STOCK', 'Warehouse and catalog'],
    ['RFQ', 'Request for quotation'],
    ['LOGISTICS', 'Logistics'],
    ['ALERT', 'Alert'],
  ] as const)('%s gets its own icon and an accessible type label', (type, label) => {
    const { container } = render(<NotificationItem notification={{ ...base, type }} />);
    expect(container.querySelector(`[data-type="${type}"]`)?.getAttribute('title')).toBe(label);
    expect(screen.getByRole('button').textContent).toContain(`${label}: `);
    expect(screen.getByText('Низкий остаток: FS-23-500')).toBeTruthy();
  });

  it('shows the section label from the server in the meta line', () => {
    render(<NotificationItem notification={base} />);
    expect(screen.getByText(/Склад$/)).toBeTruthy();
  });
});
