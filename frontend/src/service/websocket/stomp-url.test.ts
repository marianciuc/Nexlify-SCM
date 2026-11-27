import { describe, expect, it } from 'vitest';

import { stompUrl } from './stomp-client';

describe('stompUrl', () => {
    it('uses the API gateway host, not a hardcoded localhost', () => {
        expect(stompUrl('http://api.nexlify.localhost')).toBe('ws://api.nexlify.localhost/ws/connect');
        expect(stompUrl('http://localhost:8090')).toBe('ws://localhost:8090/ws/connect');
    });

    it('switches to wss for https and keeps a path prefix', () => {
        expect(stompUrl('https://example.test/gw/')).toBe('wss://example.test/gw/ws/connect');
    });

    it('falls back to the page origin for an empty base', () => {
        expect(stompUrl('')).toBe(`${window.location.origin.replace(/^http/, 'ws')}/ws/connect`);
    });
});
