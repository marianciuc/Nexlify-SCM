// An order that was created by "Zatwierdź" / "Wyślij" and then refused by the server moves from `/…/new` to its own
// screen (the draft exists). The screen of `/new` is gone by then, so its error waits here for the screen of the order.

const flashes = new Map<string, unknown>();

export const setOrderFlash = (orderId: string, error: unknown) => void flashes.set(orderId, error);
export const peekOrderFlash = (orderId: string | undefined): unknown => (orderId ? flashes.get(orderId) : undefined);
export const clearOrderFlash = (orderId: string | undefined) => void (orderId && flashes.delete(orderId));
