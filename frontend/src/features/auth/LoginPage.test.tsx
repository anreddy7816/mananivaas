import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import '../../i18n';
import i18n, { takePreLoginChoice } from '../../i18n';
import { AuthProvider } from '../../auth/AuthContext';
import { AppRoutes, createQueryClient } from '../../App';

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function renderAt(path: string) {
  return render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('LoginPage', () => {
  let fetchMock: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    takePreLoginChoice(); // clear module state left by earlier tests
    await i18n.changeLanguage('en-IN');
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows labelled fields and a generic error on bad credentials', async () => {
    fetchMock.mockImplementation((url: string) => {
      if (url === '/api/v1/auth/refresh') return Promise.resolve(jsonResponse(401, { code: 'AUTH_SESSION_INVALID' }));
      if (url === '/api/v1/auth/login') return Promise.resolve(jsonResponse(401, { code: 'AUTH_INVALID_CREDENTIALS', detail: 'x' }));
      return Promise.reject(new Error('unexpected ' + url));
    });
    renderAt('/login');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Email or mobile number'), 'ravi@example.test');
    await user.type(screen.getByLabelText('Password'), 'wrong-password');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email/mobile or password is incorrect.');
  });

  it('validates required fields before calling the API', async () => {
    fetchMock.mockResolvedValue(jsonResponse(401, { code: 'AUTH_SESSION_INVALID' }));
    renderAt('/login');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Sign in' }));
    expect(await screen.findAllByText('This field is required.')).toHaveLength(2);
    expect(fetchMock).toHaveBeenCalledTimes(1); // only the initial session-restore attempt
  });

  it('switches the whole page to Telugu', async () => {
    fetchMock.mockResolvedValue(jsonResponse(401, { code: 'AUTH_SESSION_INVALID' }));
    renderAt('/login');
    const user = userEvent.setup();
    await user.selectOptions(await screen.findByLabelText('Language'), 'te-IN');
    expect(await screen.findByRole('heading', { name: 'సైన్ ఇన్' })).toBeInTheDocument();
    expect(screen.getByLabelText('ఇమెయిల్ లేదా మొబైల్ నంబర్')).toBeInTheDocument();
  });

  it('signs in and lands a single-society resident on their home', async () => {
    const me = {
      id: 'u1', fullName: 'Demo Resident', email: 'r@x.test', mobile: null, locale: 'en-IN', superAdmin: false,
      memberships: [{ apartmentId: 'apt-1', apartmentName: 'Green View', apartmentCode: 'GV', apartmentStatus: 'ACTIVE',
        roles: ['RESIDENT'], flats: [{ flatId: 'f1', label: 'A-101' }] }],
    };
    fetchMock.mockImplementation((url: string, init?: RequestInit) => {
      if (url === '/api/v1/auth/refresh') return Promise.resolve(jsonResponse(401, { code: 'AUTH_SESSION_INVALID' }));
      if (url === '/api/v1/auth/login') return Promise.resolve(jsonResponse(200, { accessToken: 'tok', tokenType: 'Bearer', expiresIn: 900 }));
      if (url === '/api/v1/me') {
        expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer tok');
        return Promise.resolve(jsonResponse(200, me));
      }
      return Promise.reject(new Error('unexpected ' + url));
    });
    renderAt('/login');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Email or mobile number'), 'r@x.test');
    await user.type(screen.getByLabelText('Password'), 'Correct-Horse-9');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('heading', { name: 'My home' })).toBeInTheDocument();
    expect(screen.getByText('A-101')).toBeInTheDocument();
    expect(window.localStorage.getItem('tok')).toBeNull();
  });
});
