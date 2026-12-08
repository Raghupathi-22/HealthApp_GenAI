// Thin wrapper around notistack so pages can show success/error toasts with one call.
import { useCallback, useMemo } from 'react';
import { useSnackbar } from 'notistack';
import { getErrorMessage } from '../utils/formatters';

export function useNotify() {
  const { enqueueSnackbar } = useSnackbar();
  const success = useCallback((msg) => enqueueSnackbar(msg, { variant: 'success' }), [enqueueSnackbar]);
  const info = useCallback((msg) => enqueueSnackbar(msg, { variant: 'info' }), [enqueueSnackbar]);
  const error = useCallback(
    (errOrMsg, fallback) =>
      enqueueSnackbar(typeof errOrMsg === 'string' ? errOrMsg : getErrorMessage(errOrMsg, fallback), {
        variant: 'error',
      }),
    [enqueueSnackbar],
  );
  return useMemo(() => ({ success, info, error }), [success, info, error]);
}

export default useNotify;
