import * as React from 'react';

/** Set by KpiGrid: the KpiCard is a plate inside one joined enamel strip, at position `index`. */
export const KpiStripContext = React.createContext<{ index: number } | null>(null);
