import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';

export interface WarehouseOption {
  code: string;
  name: string;
}

/** The company's own warehouses (code and name), for selects and labels; empty while loading. */
export function useWarehouseOptions(): { options: WarehouseOption[]; nameOf: (code: string | undefined) => string } {
  const query = useSellerWarehousesQuery();
  const options = (query.data ?? []).map(w => ({ code: w.code, name: w.name }));
  const nameOf = (code: string | undefined) => (code ? (options.find(o => o.code === code)?.name ?? code) : '');
  return { options, nameOf };
}
