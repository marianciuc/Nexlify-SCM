import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { DEFAULT_MAX_BYTES, FileUpload, validateFile } from '../FileUpload';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

const MB = 1024 * 1024;
const file = (name: string, type: string, size: number) => {
  const f = new File(['x'], name, { type });
  Object.defineProperty(f, 'size', { value: size });
  return f;
};

describe('validateFile', () => {
  it('accepts PDF, JPG and PNG up to 10 MB', () => {
    expect(validateFile(file('KRS_odpis_2026.pdf', 'application/pdf', 3.4 * MB))).toBeNull();
    expect(validateFile(file('skan.jpg', 'image/jpeg', 1 * MB))).toBeNull();
    expect(validateFile(file('skan.png', 'image/png', DEFAULT_MAX_BYTES))).toBeNull();
  });

  it('accepts by extension when the browser gives no MIME type', () => {
    expect(validateFile(file('faktura.PDF', '', MB))).toBeNull();
  });

  it('rejects files over 10 MB with size and limit', () => {
    expect(validateFile(file('KRS_odpis_2026.pdf', 'application/pdf', 14 * MB))).toEqual({
      code: 'too-large',
      size: '14 MB',
      limit: '10 MB',
    });
  });

  it('rejects other formats', () => {
    expect(validateFile(file('umowa.docx', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', MB))).toEqual({
      code: 'bad-type',
      types: 'PDF, JPG, PNG',
    });
  });
});

describe('FileUpload', () => {
  it('passes valid files on and lists rejected ones with the reason (copy from vault 85)', () => {
    const onFilesSelected = vi.fn();
    const { container } = render(<FileUpload onFilesSelected={onFilesSelected} multiple />);
    expect(screen.getByText('Przeciągnij pliki lub wybierz z dysku')).toBeTruthy();
    const input = container.querySelector('input[type="file"]')!;

    fireEvent.change(input, {
      target: { files: [file('ok.pdf', 'application/pdf', MB), file('KRS_odpis_2026.pdf', 'application/pdf', 14 * MB)] },
    });

    expect(onFilesSelected).toHaveBeenCalledTimes(1);
    expect(onFilesSelected.mock.calls[0]![0]).toHaveLength(1);
    expect(screen.getByText('Plik ma 14 MB — limit to 10 MB.')).toBeTruthy();
  });

  it('renders uploading progress and done states from items', () => {
    render(
      <FileUpload
        onFilesSelected={() => undefined}
        items={[
          { id: '1', name: 'a.pdf', size: 3.4 * MB, status: 'uploading', progress: 35 },
          { id: '2', name: 'b.pdf', size: 3.4 * MB, status: 'done' },
        ]}
        multiple
      />
    );
    expect(screen.getByText(/1,2 MB z 3,4 MB · 35 %/)).toBeTruthy();
    expect(screen.getByText('3,4 MB · przesłano')).toBeTruthy();
  });
});
