import { Toaster as Sonner } from 'sonner';
import type { ToasterProps } from 'sonner';

/** RAL toast plates: white enamel, 1px border, overlay shadow, near-square corners (rounded-lg = 4px). */
const toastClassNames: NonNullable<ToasterProps['toastOptions']>['classNames'] = {
  toast: 'rounded-lg! border! border-border! shadow-lg! font-sans',
  title: 'font-semibold text-popover-foreground',
  description: 'text-muted-foreground!',
  actionButton:
    'rounded-md! bg-signal! text-signal-foreground! font-semibold hover:bg-signal-hover!',
  cancelButton: 'rounded-md! bg-muted! text-foreground!',
  closeButton: 'rounded-sm! border-border! bg-popover! text-muted-foreground! hover:text-foreground!',
};

const Toaster = ({ toastOptions, ...props }: ToasterProps) => {
  // Since we're not using Next.js theme provider, we'll use system theme
  const theme = 'system';

  return (
    <Sonner
      theme={theme as ToasterProps['theme']}
      className='toaster group'
      style={
        {
          '--normal-bg': 'var(--popover)',
          '--normal-text': 'var(--popover-foreground)',
          '--normal-border': 'var(--border)',
          '--success-bg': 'var(--status-success-bg)',
          '--success-text': 'var(--status-success-fg)',
          '--success-border': 'var(--status-success-border)',
          '--info-bg': 'var(--status-info-bg)',
          '--info-text': 'var(--status-info-fg)',
          '--info-border': 'var(--status-info-border)',
          '--warning-bg': 'var(--status-warning-bg)',
          '--warning-text': 'var(--status-warning-fg)',
          '--warning-border': 'var(--status-warning-border)',
          '--error-bg': 'var(--status-danger-bg)',
          '--error-text': 'var(--status-danger-fg)',
          '--error-border': 'var(--status-danger-border)',
          '--border-radius': 'var(--radius)',
        } as React.CSSProperties
      }
      toastOptions={{
        ...toastOptions,
        classNames: { ...toastClassNames, ...toastOptions?.classNames },
      }}
      {...props}
    />
  );
};

export { Toaster };
