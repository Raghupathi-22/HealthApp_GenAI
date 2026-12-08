// AI chat endpoints: sessions CRUD and messages (Java persists and delegates to the Python AI service).
import axiosClient from './axiosClient';

export const chatApi = {
  listSessions: () => axiosClient.get('/chat/sessions').then((r) => r.data),
  createSession: (title) =>
    axiosClient.post('/chat/sessions', title ? { title } : {}).then((r) => r.data),
  deleteSession: (id) => axiosClient.delete(`/chat/sessions/${id}`).then(() => undefined),
  listMessages: (sessionId) =>
    axiosClient.get(`/chat/sessions/${sessionId}/messages`).then((r) => r.data),
  /** Returns the assistant reply ChatMessageDto. */
  sendMessage: (sessionId, content) =>
    axiosClient
      .post(`/chat/sessions/${sessionId}/messages`, { content }, { timeout: 120000 })
      .then((r) => r.data),
};

export default chatApi;
