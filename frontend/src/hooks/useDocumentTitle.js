// Sets the browser tab title for the current page.
import { useEffect } from 'react';

export function useDocumentTitle(title) {
  useEffect(() => {
    document.title = title ? `${title} · HealthAI` : 'HealthAI Platform';
  }, [title]);
}

export default useDocumentTitle;
