import { createFileRoute } from '@tanstack/react-router';
import type * as React from 'react';

import { LanguageSwitcher } from '@/components/LanguageSwitcher';
import { ThemeToggle } from '@/components/ThemeToggle';

/**
 * Dev-only component gallery (`/dev/components`, no auth guard). Every module in `src/dev/gallery/*.tsx`
 * default-exports `{ title, Component }` and is rendered as one section. Production builds render nothing.
 */
interface GallerySection {
  title: string;
  Component: React.FC;
}

const modules = import.meta.env.DEV
  ? import.meta.glob<{ default: GallerySection }>('/src/dev/gallery/*.tsx', { eager: true })
  : {};

const sections = Object.entries(modules)
  .sort(([a], [b]) => a.localeCompare(b))
  .map(([path, mod]) => ({ id: path.replace(/^.*\/|\.tsx$/g, ''), ...mod.default }));

function ComponentsGallery() {
  if (!import.meta.env.DEV) return null;
  return (
    <div className='min-h-screen bg-background text-foreground'>
      <header className='sticky top-0 z-30 flex items-center gap-4 border-b border-border bg-background/95 px-4 py-3 backdrop-blur sm:px-8'>
        <h1 className='type-heading-2 flex-1'>Component gallery</h1>
        <nav aria-label='Sections' className='hidden gap-3 md:flex'>
          {sections.map((s) => (
            <a key={s.id} href={`#${s.id}`} className='type-body text-muted-foreground hover:text-foreground'>
              {s.title}
            </a>
          ))}
        </nav>
        <LanguageSwitcher />
        <ThemeToggle />
      </header>
      <main className='mx-auto flex max-w-[1184px] flex-col gap-16 px-4 py-8 sm:px-8'>
        {sections.map(({ id, title, Component }) => (
          <section key={id} id={id} aria-labelledby={`${id}-title`} className='flex scroll-mt-20 flex-col gap-8'>
            <h2 id={`${id}-title`} className='type-heading-1 border-b border-border pb-3'>
              {title}
            </h2>
            <Component />
          </section>
        ))}
      </main>
    </div>
  );
}

export const Route = createFileRoute('/dev/components')({ component: ComponentsGallery });
