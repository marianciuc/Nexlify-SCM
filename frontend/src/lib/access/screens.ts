/**
 * Screen registry: route → roles allowed to open it.
 * Generated from vault `80-Design/82 - Реестр экранов и состояний.md` (authoritative for routes and roles).
 * Only SPA routes with a role list are kept; PUBLIC / ALL / overlay / external entries are omitted.
 * Routes that are not listed here are open to every member of the owning workspace.
 */
import type { RoleCode } from './roles';

export interface ScreenEntry {
  id: string;
  /** Route pattern; `$param` matches one path segment; `?k=v` must be present in the URL search. */
  path: string;
  roles: RoleCode[];
}

export const SCREENS: ScreenEntry[] = [
  { id: 'SCR-101', path: '/buyer/dashboard', roles: ['BUY', 'OWN', 'CFN'] }, // Pulpit zakupów
  { id: 'SCR-102', path: '/buyer/catalog', roles: ['BUY', 'OWN'] }, // Katalog produktów
  { id: 'SCR-103', path: '/buyer/catalog/$masterProductId', roles: ['BUY', 'OWN'] }, // Karta produktu
  { id: 'SCR-104', path: '/buyer/cart', roles: ['BUY', 'OWN'] }, // Koszyk
  { id: 'SCR-105', path: '/buyer/checkout', roles: ['BUY', 'OWN'] }, // Zamówienie (checkout)
  { id: 'SCR-106', path: '/buyer/checkout/done', roles: ['BUY', 'OWN'] }, // Zamówienia złożone
  { id: 'SCR-107', path: '/buyer/orders', roles: ['BUY', 'OWN', 'CFN'] }, // Zamówienia
  { id: 'SCR-108', path: '/buyer/orders/$orderId', roles: ['BUY', 'OWN', 'CFN'] }, // Zamówienie — szczegóły
  { id: 'SCR-109', path: '/buyer/invoices', roles: ['BUY', 'OWN', 'CFN'] }, // Faktury
  { id: 'SCR-110', path: '/buyer/invoices/$invoiceId', roles: ['BUY', 'OWN', 'CFN'] }, // Faktura — szczegóły
  { id: 'SCR-112', path: '/buyer/payments/return', roles: ['BUY', 'OWN', 'CFN'] }, // Wynik płatności
  { id: 'SCR-113', path: '/buyer/requests', roles: ['BUY', 'OWN'] }, // Zapytania ofertowe
  { id: 'SCR-114', path: '/buyer/requests/new?step=1', roles: ['BUY', 'OWN'] }, // Nowe zapytanie — parametry
  { id: 'SCR-115', path: '/buyer/requests/new?step=2', roles: ['BUY', 'OWN'] }, // Nowe zapytanie — pozycje
  { id: 'SCR-116', path: '/buyer/requests/new?step=3', roles: ['BUY', 'OWN'] }, // Nowe zapytanie — sprzedawcy
  { id: 'SCR-117', path: '/buyer/requests/new?step=4', roles: ['BUY', 'OWN'] }, // Nowe zapytanie — podsumowanie
  { id: 'SCR-118', path: '/buyer/requests/$requestId', roles: ['BUY', 'OWN'] }, // Zapytanie — przebieg
  { id: 'SCR-119', path: '/buyer/requests/$requestId/compare', roles: ['BUY', 'OWN'] }, // Porównanie ofert
  { id: 'SCR-120', path: '/buyer/requests/$requestId/award', roles: ['BUY', 'OWN'] }, // Przydział zapytania
  { id: 'SCR-121', path: '/buyer/requests/$requestId/result', roles: ['BUY', 'OWN'] }, // Przydział zakończony
  { id: 'SCR-122', path: '/buyer/claims', roles: ['BUY', 'OWN'] }, // Spory
  { id: 'SCR-123', path: '/buyer/claims/$disputeId', roles: ['BUY', 'OWN'] }, // Spór — szczegóły
  { id: 'SCR-124', path: '/buyer/contracts', roles: ['BUY', 'OWN'] }, // Umowy cenowe
  { id: 'SCR-125', path: '/buyer/finance', roles: ['CFN', 'OWN'] }, // Finanse (zakupy)
  { id: 'SCR-201', path: '/supplier/dashboard', roles: ['SAL', 'OWN', 'CFN'] }, // Pulpit sprzedaży
  { id: 'SCR-202', path: '/supplier/offers', roles: ['SAL', 'OWN'] }, // Moje oferty
  { id: 'SCR-203', path: '/supplier/offers/$offerId', roles: ['SAL', 'OWN'] }, // Oferta — szczegóły
  { id: 'SCR-204', path: '/supplier/pricing', roles: ['SAL', 'OWN'] }, // Cenniki
  { id: 'SCR-205', path: '/supplier/pricing/markup', roles: ['SAL', 'OWN'] }, // Reguły narzutu
  { id: 'SCR-206', path: '/supplier/catalog/new?step=find', roles: ['SAL', 'OWN'] }, // Nowy produkt — wyszukaj
  { id: 'SCR-207', path: '/supplier/catalog/new?step=offer', roles: ['SAL', 'OWN'] }, // Nowy produkt — oferta do istniejącego
  { id: 'SCR-208', path: '/supplier/catalog/new?step=proposal', roles: ['SAL', 'OWN'] }, // Nowy produkt — zgłoszenie
  { id: 'SCR-209', path: '/supplier/catalog/new?step=price', roles: ['SAL', 'OWN'] }, // Nowy produkt — ceny
  { id: 'SCR-210', path: '/supplier/catalog/new?step=stock', roles: ['SAL', 'OWN'] }, // Nowy produkt — stany
  { id: 'SCR-211', path: '/supplier/catalog/new?step=review', roles: ['SAL', 'OWN'] }, // Nowy produkt — podsumowanie
  { id: 'SCR-212', path: '/supplier/catalog/proposals', roles: ['SAL', 'OWN'] }, // Zgłoszenia produktów
  { id: 'SCR-213', path: '/supplier/orders', roles: ['SAL', 'OWN', 'CFN', 'WOP'] }, // Zamówienia sprzedaży
  { id: 'SCR-214', path: '/supplier/orders/$orderId', roles: ['SAL', 'OWN', 'CFN'] }, // Zamówienie sprzedaży — szczegóły
  { id: 'SCR-215', path: '/supplier/pricing/contracts', roles: ['SAL', 'OWN'] }, // Umowy cenowe
  { id: 'SCR-216', path: '/supplier/pricing/contracts/$contractId', roles: ['SAL', 'OWN'] }, // Umowa — szczegóły
  { id: 'SCR-217', path: '/supplier/bids/board', roles: ['SAL', 'OWN'] }, // Zapytania dla mnie
  { id: 'SCR-218', path: '/supplier/bids/board/$rfqId', roles: ['SAL', 'OWN'] }, // Zapytanie — szczegóły
  { id: 'SCR-219', path: '/supplier/bids/$rfqId/submit', roles: ['SAL', 'OWN'] }, // Formularz oferty
  { id: 'SCR-220', path: '/supplier/bids', roles: ['SAL', 'OWN'] }, // Moje oferty w zapytaniach
  { id: 'SCR-221', path: '/supplier/bids/counter/$counterId', roles: ['SAL', 'OWN'] }, // Odpowiedź na kontrpropozycję
  { id: 'SCR-222', path: '/supplier/profit', roles: ['SAL', 'OWN', 'CFN'] }, // Rentowność
  { id: 'SCR-223', path: '/supplier/profit/$orderId', roles: ['SAL', 'OWN', 'CFN'] }, // Rentowność zamówienia
  { id: 'SCR-224', path: '/supplier/inventory/abc-xyz', roles: ['SAL', 'OWN', 'WSV'] }, // Analiza ABC/XYZ
  { id: 'SCR-226', path: '/supplier/finance', roles: ['CFN', 'OWN'] }, // Finanse sprzedawcy
  { id: 'SCR-228', path: '/supplier/payments', roles: ['SAL', 'OWN', 'CFN'] }, // Płatności sprzedawcy (WS-8)
  { id: 'SCR-227', path: '/supplier/scorecard', roles: ['SAL', 'OWN'] }, // Ocena sprzedawcy
  { id: 'SCR-301', path: '/supplier/inventory/map', roles: ['WSV', 'OWN', 'WOP'] }, // Magazyny
  { id: 'SCR-302', path: '/supplier/inventory/stock', roles: ['WOP', 'WSV', 'SAL', 'OWN'] }, // Stany magazynowe
  { id: 'SCR-303', path: '/supplier/inventory/batches', roles: ['WOP', 'WSV', 'SAL', 'OWN'] }, // Partie
  { id: 'SCR-304', path: '/supplier/inventory/batches/$batchId', roles: ['WOP', 'WSV', 'SAL', 'OWN'] }, // Partia — śledzenie
  { id: 'SCR-305', path: '/supplier/orders/$orderId/trace', roles: ['WSV', 'SAL', 'OWN'] }, // Śledzenie zamówienia wstecz
  { id: 'SCR-306', path: '/supplier/inventory/documents', roles: ['WOP', 'WSV', 'OWN', 'CFN'] }, // Dokumenty magazynowe
  { id: 'SCR-307', path: '/supplier/inventory/documents/new?type=PZ', roles: ['WOP', 'WSV', 'OWN'] }, // Przyjęcie zewnętrzne (PZ)
  { id: 'SCR-308', path: '/supplier/inventory/documents/new?type={RW,PW,MM}', roles: ['WOP', 'WSV', 'OWN'] }, // Dokument RW / PW / MM
  { id: 'SCR-309', path: '/supplier/inventory/documents/new?type=PZK', roles: ['WSV', 'OWN', 'CFN'] }, // Korekta kosztu (PZK)
  { id: 'SCR-310', path: '/supplier/inventory/documents/$docId', roles: ['WOP', 'WSV', 'OWN', 'CFN'] }, // Dokument — szczegóły
  { id: 'SCR-311', path: '/supplier/inventory/stocktakes', roles: ['WSV', 'OWN', 'WOP'] }, // Inwentaryzacje
  { id: 'SCR-312', path: '/supplier/inventory/stocktakes/$id', roles: ['WOP', 'WSV', 'OWN'] }, // Arkusz spisu
  { id: 'SCR-313', path: '/supplier/inventory/transfers', roles: ['WSV', 'OWN'] }, // Przesunięcia
  { id: 'SCR-314', path: '/supplier/inventory/transfers/$id', roles: ['WSV', 'OWN'] }, // Przesunięcie — szczegóły
  { id: 'SCR-315', path: '/supplier/inventory/rebalance', roles: ['WSV', 'OWN'] }, // Rebalansowanie
  // Kurierzy (WS-7): dispatch by courier; the COURIERS module is checked by the menu and the server (402)
  { id: 'SCR-K01', path: '/supplier/couriers', roles: ['OWN', 'SAL', 'WOP', 'WSV', 'FLM'] }, // Przesyłki kurierskie
  { id: 'SCR-K02', path: '/supplier/couriers/$id', roles: ['OWN', 'SAL', 'WOP', 'WSV', 'FLM'] }, // Przesyłka kurierska — szczegóły
  { id: 'SCR-316', path: '/supplier/orders?view=fulfillment', roles: ['WOP', 'WSV', 'SAL', 'OWN'] }, // Do realizacji
  { id: 'SCR-317', path: '/supplier/orders/$orderId/fulfillment', roles: ['WOP', 'WSV', 'OWN'] }, // Kompletacja zamówienia
  { id: 'SCR-318', path: '/supplier/loading', roles: ['WOP', 'WSV', 'OWN'] }, // Załadunki
  { id: 'SCR-319', path: '/supplier/loading/$slotId', roles: ['WOP', 'WSV', 'OWN'] }, // Załadunek — slot
  { id: 'SCR-320', path: '/supplier/inventory/products', roles: ['WOP', 'WSV', 'OWN', 'SAL', 'CFN'] }, // Towary
  { id: 'SCR-321', path: '/supplier/inventory/products/$productId', roles: ['WOP', 'WSV', 'OWN', 'SAL', 'CFN'] }, // Towar — karta
  { id: 'SCR-322', path: '/supplier/inventory/import', roles: ['WSV', 'OWN'] }, // Import stanów otwarcia
  { id: 'SCR-323', path: '/supplier/inventory/mixups', roles: ['WOP', 'WSV', 'OWN'] }, // Przesorty
  // Direct sales and purchases (WS-2): /supplier/inventory/trade/…, one group in the Magazyn and the Sprzedaż sidebars.
  { id: 'SCR-T01', path: '/supplier/inventory/trade/counterparties', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Kontrahenci
  { id: 'SCR-T02', path: '/supplier/inventory/trade/counterparties/new', roles: ['OWN', 'WSV', 'SAL', 'BUY'] }, // Kontrahent — formularz
  { id: 'SCR-T03', path: '/supplier/inventory/trade/counterparties/$id', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Kontrahent — karta
  { id: 'SCR-T04', path: '/supplier/inventory/trade/price-lists', roles: ['OWN', 'WSV', 'SAL', 'BUY', 'CFN'] }, // Cenniki
  { id: 'SCR-T05', path: '/supplier/inventory/trade/price-lists/$id', roles: ['OWN', 'WSV', 'SAL', 'BUY', 'CFN'] }, // Cennik
  { id: 'SCR-T06', path: '/supplier/inventory/trade/sales-orders', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Zamówienia klientów
  { id: 'SCR-T07', path: '/supplier/inventory/trade/sales-orders/$id', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Zamówienie klienta
  { id: 'SCR-T08', path: '/supplier/inventory/trade/purchase-orders', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Zamówienia do dostawców
  { id: 'SCR-T09', path: '/supplier/inventory/trade/purchase-orders/$id', roles: ['OWN', 'WSV', 'WOP', 'SAL', 'BUY', 'CFN'] }, // Zamówienie do dostawcy
  { id: 'SCR-T10', path: '/supplier/inventory/trade/reports', roles: ['OWN', 'WSV', 'SAL', 'BUY', 'CFN'] }, // Raporty sprzedaży i zakupów
  { id: 'SCR-T11', path: '/supplier/inventory/trade/invoices', roles: ['OWN', 'WSV', 'SAL', 'CFN'] }, // Faktury
  { id: 'SCR-T12', path: '/supplier/inventory/trade/invoices/$id', roles: ['OWN', 'WSV', 'SAL', 'CFN'] }, // Faktura — karta
  // Cash desk and settlements (WS-4): /supplier/inventory/finance/…, one group "Finanse" in the Magazyn and the Sprzedaż sidebars.
  { id: 'SCR-F01', path: '/supplier/inventory/finance/cash', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Kasa
  { id: 'SCR-F02', path: '/supplier/inventory/finance/cash/$registerId', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Kasa — dokumenty i raporty
  { id: 'SCR-F03', path: '/supplier/inventory/finance/payments', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Płatności
  { id: 'SCR-F04', path: '/supplier/inventory/finance/payments/$id', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Płatność — karta
  { id: 'SCR-F05', path: '/supplier/inventory/finance/settlements', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Rozrachunki
  { id: 'SCR-F06', path: '/supplier/inventory/finance/settlements/$counterpartyId', roles: ['OWN', 'CFN', 'SAL', 'WSV'] }, // Rozrachunki — kontrahent
  { id: 'SCR-F07', path: '/supplier/inventory/finance/purchase-invoices', roles: ['OWN', 'CFN', 'SAL', 'WSV', 'BUY'] }, // Faktury zakupu
  { id: 'SCR-F08', path: '/supplier/inventory/finance/purchase-invoices/$id', roles: ['OWN', 'CFN', 'SAL', 'WSV', 'BUY'] }, // Faktura zakupu — karta
  // Analysis and forecast (WS-5): /supplier/inventory/analysis/…, one group "Analiza" in the Magazyn and the Sprzedaż sidebars.
  // Replaces the SCR-225 stub; /supplier/inventory/forecast redirects to A01.
  { id: 'SCR-A01', path: '/supplier/inventory/analysis/replenishment', roles: ['OWN', 'WSV', 'SAL', 'CFN', 'BUY'] }, // Uzupełnianie i prognoza
  { id: 'SCR-A02', path: '/supplier/inventory/analysis/products/$productId', roles: ['OWN', 'WSV', 'SAL', 'CFN', 'BUY'] }, // Produkt — prognoza i obliczenia
  { id: 'SCR-A03', path: '/supplier/inventory/analysis/stock-health', roles: ['OWN', 'WSV', 'SAL', 'CFN', 'BUY'] }, // Zapasy martwe i wiek
  { id: 'SCR-A04', path: '/supplier/inventory/analysis/prices', roles: ['OWN', 'WSV', 'SAL', 'CFN', 'BUY'] }, // Ceny zakupu i koszty
  { id: 'SCR-401', path: '/logistics/reports', roles: ['PLN', 'DSP'] }, // Raporty logistyki
  { id: 'SCR-402', path: '/logistics/planner', roles: ['PLN'] }, // Planowanie tras
  { id: 'SCR-403', path: '/logistics/planner/runs/$runId', roles: ['PLN'] }, // Wynik planowania
  { id: 'SCR-404', path: '/logistics/pool', roles: ['PLN', 'DSP'] }, // Pula przesyłek
  { id: 'SCR-405', path: '/logistics/routes', roles: ['PLN', 'DSP'] }, // Kursy
  { id: 'SCR-406', path: '/logistics/routes/$routeId', roles: ['PLN', 'DSP'] }, // Kurs — szczegóły
  { id: 'SCR-407', path: '/logistics/map', roles: ['DSP', 'PLN'] }, // Mapa na żywo
  { id: 'SCR-408', path: '/logistics/fleet', roles: ['DSP', 'PLN'] }, // Flota
  { id: 'SCR-409', path: '/logistics/fleet/$vehicleId', roles: ['DSP', 'PLN'] }, // Pojazd — szczegóły
  { id: 'SCR-410', path: '/logistics/fleet/types', roles: ['PLN'] }, // Typy pojazdów
  { id: 'SCR-411', path: '/logistics/drivers', roles: ['DSP', 'PLN'] }, // Kierowcy
  { id: 'SCR-412', path: '/logistics/depots', roles: ['PLN'] }, // Bazy (depoty)
  { id: 'SCR-413', path: '/logistics/docks', roles: ['PLN', 'DSP'] }, // Doki i sloty
  { id: 'SCR-414', path: '/logistics/transfers', roles: ['PLN'] }, // Przesunięcia w puli
  { id: 'SCR-415', path: '/logistics/at-risk', roles: ['DSP', 'PLN'] }, // Przesyłki zagrożone
  { id: 'SCR-416', path: '/logistics/documents', roles: ['PLN', 'DSP'] }, // Dokumenty przewozowe
  { id: 'SCR-417', path: '/logistics/hubs', roles: ['HUB'] }, // Huby przeładunkowe
  { id: 'SCR-418', path: '/logistics/settings', roles: ['PLN'] }, // Ustawienia planowania
  // Partner fleet (WS-6): thin routes of the `transport` workspace over the /logistics screens (decision 11).
  { id: 'SCR-TR01', path: '/transport/reports', roles: ['FLM', 'OWN'] }, // Raporty transportu
  { id: 'SCR-TR02', path: '/transport/planner', roles: ['FLM', 'OWN'] }, // Planowanie tras
  { id: 'SCR-TR03', path: '/transport/planner/runs/$runId', roles: ['FLM', 'OWN'] }, // Wynik planowania
  { id: 'SCR-TR04', path: '/transport/routes', roles: ['FLM', 'OWN'] }, // Kursy
  { id: 'SCR-TR05', path: '/transport/routes/$routeId', roles: ['FLM', 'OWN'] }, // Kurs — szczegóły
  { id: 'SCR-TR06', path: '/transport/map', roles: ['FLM', 'OWN'] }, // Mapa na żywo
  { id: 'SCR-TR07', path: '/transport/fleet', roles: ['FLM', 'OWN'] }, // Flota
  { id: 'SCR-TR08', path: '/transport/fleet/$vehicleId', roles: ['FLM', 'OWN'] }, // Pojazd — szczegóły
  { id: 'SCR-TR09', path: '/transport/drivers', roles: ['FLM', 'OWN'] }, // Kierowcy
  { id: 'SCR-TR10', path: '/transport/depots', roles: ['FLM', 'OWN'] }, // Bazy (depoty)
  { id: 'SCR-TR11', path: '/transport/settings', roles: ['FLM', 'OWN'] }, // Ustawienia transportu
  { id: 'SCR-TR12', path: '/transport/history', roles: ['FLM', 'OWN'] }, // Historia zmian
  { id: 'SCR-TR13', path: '/transport/pool', roles: ['FLM', 'OWN'] }, // Pula przesyłek (ZAM i ZS)
  { id: 'SCR-TR14', path: '/transport/documents', roles: ['FLM', 'OWN'] }, // Dokumenty przewozowe
  { id: 'SCR-501', path: '/driver/today', roles: ['DRV', 'FDR'] }, // Mój kurs dziś
  { id: 'SCR-502', path: '/driver/stops/$stopId?type=pickup', roles: ['DRV', 'FDR'] }, // Odbiór u sprzedawcy
  { id: 'SCR-503', path: '/driver/stops/$stopId/scan', roles: ['DRV', 'FDR'] }, // Skaner HU
  { id: 'SCR-504', path: '/driver/stops/$stopId?type=delivery', roles: ['DRV', 'FDR'] }, // Dostawa do odbiorcy
  { id: 'SCR-505', path: '/driver/stops/$stopId/pod', roles: ['DRV', 'FDR'] }, // Potwierdzenie doręczenia
  { id: 'SCR-506', path: '/driver/map', roles: ['DRV', 'FDR'] }, // Mapa trasy
  { id: 'SCR-507', path: '/driver/finish', roles: ['DRV', 'FDR'] }, // Zakończ kurs
  { id: 'SCR-508', path: '/driver/documents', roles: ['DRV', 'FDR'] }, // Dokumenty kursu
  { id: 'SCR-601', path: '/admin/finance', roles: ['FIN'] }, // Finanse platformy
  { id: 'SCR-602', path: '/admin/finance/commissions', roles: ['FIN'] }, // Naliczenia prowizji
  { id: 'SCR-603', path: '/admin/finance/rates', roles: ['FIN'] }, // Stawki prowizji
  { id: 'SCR-604', path: '/admin/finance/transfers', roles: ['FIN'] }, // Płatności przelewem
  { id: 'SCR-605', path: '/admin/risk/reviews', roles: ['FIN', 'MOD'] }, // Kolejka weryfikacji ryzyka
  { id: 'SCR-606', path: '/admin/risk/reviews/$reviewId', roles: ['FIN', 'MOD'] }, // Weryfikacja zamówienia
  { id: 'SCR-607', path: '/admin/risk/companies', roles: ['FIN', 'MOD'] }, // Oceny ryzyka firm
  { id: 'SCR-608', path: '/admin/finance/refunds', roles: ['FIN'] }, // Zwroty ręczne
  { id: 'SCR-700', path: '/admin', roles: ['ADM', 'VER', 'CAT', 'MOD', 'FIN'] }, // Pulpit platformy
  { id: 'SCR-701', path: '/admin/catalog/moderation', roles: ['CAT'] }, // Moderacja katalogu
  { id: 'SCR-702', path: '/admin/catalog/moderation/$proposalId', roles: ['CAT'] }, // Zgłoszenie — przegląd
  { id: 'SCR-703', path: '/admin/catalog/duplicates', roles: ['CAT'] }, // Duplikaty
  { id: 'SCR-704', path: '/admin/catalog/duplicates/$pairId', roles: ['CAT'] }, // Scalanie produktów
  { id: 'SCR-705', path: '/admin/catalog/attributes', roles: ['CAT'] }, // Atrybuty kategorii
  { id: 'SCR-706', path: '/admin/catalog/products', roles: ['CAT'] }, // Produkty katalogu
  { id: 'SCR-707', path: '/admin/catalog/products/$id', roles: ['CAT'] }, // Produkt — edycja
  { id: 'SCR-711', path: '/admin/verification', roles: ['VER'] }, // Weryfikacja firm (KYB)
  { id: 'SCR-712', path: '/admin/verification/$caseId', roles: ['VER'] }, // Wniosek KYB
  { id: 'SCR-721', path: '/admin/companies', roles: ['MOD', 'ADM', 'VER'] }, // Firmy
  { id: 'SCR-722', path: '/admin/companies/$companyId', roles: ['MOD', 'ADM', 'VER', 'FIN'] }, // Firma — szczegóły
  { id: 'SCR-723', path: '/admin/disputes', roles: ['MOD'] }, // Spory
  { id: 'SCR-724', path: '/admin/disputes/$disputeId', roles: ['MOD'] }, // Spór — rozstrzygnięcie
  { id: 'SCR-725', path: '/admin/audit', roles: ['ADM', 'MOD'] }, // Dziennik audytu
  { id: 'SCR-726', path: '/admin/analytics', roles: ['ADM', 'FIN'] }, // Analityka platformy
  { id: 'SCR-731', path: '/admin/roles', roles: ['ADM'] }, // Role platformy
  { id: 'SCR-732', path: '/admin/settings', roles: ['ADM'] }, // Ustawienia platformy
  { id: 'SCR-801', path: '/company/onboarding', roles: ['OWN'] }, // Pierwsze kroki
  { id: 'SCR-802', path: '/company/profile', roles: ['OWN', 'CFN'] }, // Profil firmy
  { id: 'SCR-803', path: '/company/verification', roles: ['OWN'] }, // Weryfikacja firmy
  { id: 'SCR-804', path: '/company/users', roles: ['OWN'] }, // Pracownicy
  { id: 'SCR-805', path: '/company/locations', roles: ['OWN', 'BUY', 'WSV'] }, // Lokalizacje
  { id: 'SCR-806', path: '/company/integrations', roles: ['OWN'] }, // Integracje
  { id: 'SCR-807', path: '/company/integrations/$connectionId', roles: ['OWN'] }, // Połączenie — szczegóły
  { id: 'SCR-808', path: '/company/integrations/$connectionId/mapping', roles: ['OWN'] }, // Mapowanie pól
  { id: 'SCR-809', path: '/company/integrations/imports/$jobId', roles: ['OWN', 'WSV'] }, // Raport importu
  { id: 'SCR-810', path: '/company/integrations/webhooks', roles: ['OWN'] }, // Webhooki
  { id: 'SCR-811', path: '/company/integrations/webhooks/$id/log', roles: ['OWN'] }, // Log dostaw webhooków
  { id: 'SCR-812', path: '/company/integrations/exports', roles: ['OWN', 'CFN'] }, // Eksporty
  { id: 'SCR-813', path: '/company/subscription', roles: ['OWN', 'CFN'] }, // Plan i moduły (zmiana: OWN)
  { id: 'SCR-814', path: '/company/invoicing', roles: ['OWN', 'CFN'] }, // Fakturowanie i KSeF (KSeF: zmiana OWN)
];
