"use client";

import { Component } from "react";
import { AlertTriangle, RefreshCw } from "lucide-react";

interface Props {
  children: React.ReactNode;
}

interface State {
  hasError: boolean;
  error: Error | null;
}

export class ErrorBoundary extends Component<Props, State> {
  constructor(props: Props) {
    super(props);
    this.state = { hasError: false, error: null };
  }

  static getDerivedStateFromError(error: Error): State {
    return { hasError: true, error };
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="flex min-h-screen items-center justify-center bg-paper p-6">
          <div className="w-full max-w-sm rounded-[10px] border border-line bg-raised p-6 text-center">
            <div className="mx-auto mb-4 grid h-12 w-12 place-items-center rounded-[7px] border border-bad/40 bg-paper">
              <AlertTriangle className="h-5 w-5 text-bad" aria-hidden="true" />
            </div>
            <h2 className="mb-2 font-serif text-xl text-ink">Something went wrong</h2>
            <p className="mb-6 text-sm leading-relaxed text-sub">
              {this.state.error?.message || "An unexpected error occurred"}
            </p>
            <button
              onClick={() => { this.setState({ hasError: false, error: null }); window.location.reload(); }}
              className="inline-flex min-h-12 items-center gap-2 rounded-[7px] bg-ink px-4 text-sm font-medium text-paper transition-opacity hover:opacity-90"
            >
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
              Reload
            </button>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}
