import { screen } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import ChatPage from '../pages/ChatPage';
import { renderWithProviders } from './testUtils';
import { chatApi } from '../api/chatApi';

vi.mock('../api/chatApi', () => ({
  chatApi: {
    listSessions: vi.fn(),
    createSession: vi.fn(),
    deleteSession: vi.fn(),
    listMessages: vi.fn(),
    sendMessage: vi.fn(),
  },
}));

describe('ChatPage', () => {
  let originalMatchMedia;

  beforeEach(() => {
    vi.clearAllMocks();
    // Pretend we are on a desktop viewport so the session sidebar is rendered inline.
    originalMatchMedia = window.matchMedia;
    window.matchMedia = vi.fn().mockImplementation((query) => ({
      matches: /min-width/.test(query),
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    }));
    chatApi.listSessions.mockResolvedValue([
      { id: 's1', title: 'Lab results question', createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:05:00Z' },
    ]);
    chatApi.listMessages.mockResolvedValue([
      { id: 'm1', role: 'USER', content: 'Summarize my lab report', agent: null, sources: [], createdAt: '2026-12-01T10:00:00Z' },
      {
        id: 'm2',
        role: 'ASSISTANT',
        content: '## Summary\n- **Hemoglobin** is slightly low\n- Cholesterol is normal',
        agent: 'report_agent',
        sources: [{ documentId: 'd1', title: 'CBC Report', page: 1, snippet: 'Hb 11.2 g/dL', score: 0.92 }],
        createdAt: '2026-12-01T10:00:05Z',
      },
    ]);
  });

  afterEach(() => {
    window.matchMedia = originalMatchMedia;
  });

  const renderChat = (route) =>
    renderWithProviders(
      <Routes>
        <Route path="/chat" element={<ChatPage />} />
        <Route path="/chat/:sessionId" element={<ChatPage />} />
      </Routes>,
      { route },
    );

  it('shows suggested prompts and the disclaimer for a new conversation', async () => {
    renderChat('/chat');
    expect(await screen.findByText('Lab results question')).toBeInTheDocument();
    expect(screen.getByText('How can I help you today?')).toBeInTheDocument();
    expect(screen.getByText('Summarize my latest lab report')).toBeInTheDocument();
    expect(screen.getByText(/not a substitute for professional medical advice/i)).toBeInTheDocument();
  });

  it('renders the message thread with markdown, agent badge and sources', async () => {
    renderChat('/chat/s1');
    expect(await screen.findByText('Summarize my lab report')).toBeInTheDocument();
    expect(screen.getByText('Hemoglobin').tagName).toBe('STRONG');
    expect(screen.getByText('Report Analyst')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /show 1 source/i })).toBeInTheDocument();
    expect(chatApi.listMessages).toHaveBeenCalledWith('s1');
  });
});
