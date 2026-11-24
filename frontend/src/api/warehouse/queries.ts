import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { inventoryFixtures } from '@/api/catalog/fixtures';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

export function useReserveStockMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async ({ sku, quantity }: { sku: string; quantity: number }) => {
            if (!fixturesEnabled()) {
                return http('/api/v1/inventory/reserve', { method: 'POST', body: { sku, quantity } });
            }
            return fixtureResponse(() =>
                inventoryFixtures.update(
                    (item) => item.sku === sku && item.quantityAvailable >= quantity,
                    (item) => ({
                        ...item,
                        quantityAvailable: item.quantityAvailable - quantity,
                        quantityReserved: item.quantityReserved + quantity,
                    }),
                ),
            );
        },
        onSuccess: async (_result, { sku, quantity }) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.catalog.inventory(tenant) });
            toast.success(`Товар зарезервирован на складе: ${quantity} шт. (${sku})`);
        },
    });
}
