/** URL state shared by the company screens: `?dialog=DLG-8xx` (useUrlDialog) and `?scenario=` (fixture states). */
export interface CompanySearch {
  dialog?: string;
  scenario?: string;
}

const str = (value: unknown) => (typeof value === 'string' && value ? value : undefined);

export function parseCompanySearch(search: Record<string, unknown>): CompanySearch {
  const dialog = str(search.dialog);
  const scenario = str(search.scenario);
  return { ...(dialog ? { dialog } : {}), ...(scenario ? { scenario } : {}) };
}
