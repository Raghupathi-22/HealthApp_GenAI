// Catches render errors anywhere below it and shows a recoverable fallback UI
// instead of a blank screen. (Error boundaries must be class components.)
import { Component } from 'react';
import { Alert, AlertTitle, Box, Button } from '@mui/material';

export default class ErrorBoundary extends Component {
  constructor(props) {
    super(props);
    this.state = { error: null };
  }

  static getDerivedStateFromError(error) {
    return { error };
  }

  componentDidCatch(error, info) {
    console.error('UI error captured by ErrorBoundary', error, info);
  }

  handleReset = () => {
    this.setState({ error: null });
    this.props.onReset?.();
  };

  render() {
    if (this.state.error) {
      if (this.props.fallback) return this.props.fallback;
      return (
        <Box sx={{ p: 3 }}>
          <Alert
            severity="error"
            action={
              <Button color="inherit" size="small" onClick={this.handleReset}>
                Try again
              </Button>
            }
          >
            <AlertTitle>Something went wrong</AlertTitle>
            {this.state.error.message || 'An unexpected error occurred.'}
          </Alert>
        </Box>
      );
    }
    return this.props.children;
  }
}
