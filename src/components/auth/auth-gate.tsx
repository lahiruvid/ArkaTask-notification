"use client";

import { FormEvent, useCallback, useEffect, useState } from "react";
import { Briefcase, Cloud, UserRound } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { EmployeeTiles } from "@/components/employee/employee-tiles";
import { saveCloudConfig } from "@/lib/supabase";
import {
  resolveAuth,
  signInWithGoogle,
  signOut,
  type AuthSession,
  type SignInIntent,
} from "@/lib/auth";

type GateState =
  | { kind: "loading" }
  | { kind: "unconfigured" }
  | { kind: "signed-out"; message?: string; error?: boolean }
  | { kind: "ready"; session: AuthSession };

function GoogleMark() {
  return (
    <svg viewBox="0 0 48 48" className="h-4 w-4" aria-hidden>
      <path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z" />
      <path fill="#FF3D00" d="m6.3 14.7 6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z" />
      <path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z" />
      <path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z" />
    </svg>
  );
}

export function AuthGate({ children }: { children: React.ReactNode }) {
  const [state, setState] = useState<GateState>({ kind: "loading" });
  const [busy, setBusy] = useState<SignInIntent | null>(null);
  const [cloudUrl, setCloudUrl] = useState("");
  const [cloudKey, setCloudKey] = useState("");

  const refresh = useCallback(async () => {
    const result = await resolveAuth();
    switch (result.status) {
      case "unconfigured":
        setState({ kind: "unconfigured" });
        break;
      case "signed-out":
        setState({ kind: "signed-out" });
        break;
      case "denied":
        setState({ kind: "signed-out", message: result.message, error: true });
        break;
      case "error":
        setState({ kind: "signed-out", message: result.message, error: true });
        break;
      case "ok":
        setState({ kind: "ready", session: result.session });
        break;
    }
  }, []);

  useEffect(() => {
    void refresh();
    // Wakes the free Supabase project if it was paused. Best effort.
    import("@/lib/cloud-keepalive")
      .then(({ maybeRunCloudKeepAlive }) => maybeRunCloudKeepAlive())
      .catch(() => undefined);
  }, [refresh]);

  const startGoogle = async (intent: SignInIntent) => {
    setBusy(intent);
    const message = await signInWithGoogle(intent);
    // On success the browser has already left for Google.
    if (message) {
      setBusy(null);
      setState({ kind: "signed-out", message, error: true });
    }
  };

  const handleSignOut = async () => {
    await signOut();
    setState({ kind: "signed-out", message: "Signed out." });
  };

  const handleConnect = (e: FormEvent) => {
    e.preventDefault();
    saveCloudConfig({ supabaseUrl: cloudUrl, supabaseAnonKey: cloudKey });
    setCloudKey("");
    setState({ kind: "loading" });
    void refresh();
  };

  if (state.kind === "loading") {
    return (
      <div className="min-h-screen bg-slate-50 flex items-center justify-center text-sm text-slate-400">
        Checking sign-in…
      </div>
    );
  }

  if (state.kind === "ready" && state.session.role === "employee") {
    return <EmployeeTiles home={state.session} onSignOut={() => void handleSignOut()} />;
  }

  if (state.kind === "ready") {
    return <>{children}</>;
  }

  return (
    <div className="min-h-screen bg-slate-50 flex items-center justify-center p-4">
      <div className="w-full max-w-sm rounded-xl border bg-white p-6 shadow-sm space-y-5">
        <div className="flex items-center gap-3">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src="/favicon.svg" alt="" width={40} height={40} className="h-10 w-10 rounded-xl shadow-sm" />
          <div>
            <h1 className="text-xl font-black tracking-tight text-slate-900">ArkaTasks</h1>
            <p className="text-xs font-semibold uppercase tracking-wider text-slate-400">Sign in</p>
          </div>
        </div>

        {state.kind === "signed-out" && state.message ? (
          <p className={state.error ? "text-sm text-red-600" : "text-sm text-teal-700 font-medium"} role="alert">
            {state.message}
          </p>
        ) : null}

        {state.kind === "unconfigured" ? (
          <form onSubmit={handleConnect} className="space-y-3">
            <p className="text-sm text-slate-600">
              This copy of the app is not connected to Supabase. Enter the project URL and the
              public anon key (never the service_role key).
            </p>
            <div className="space-y-1.5">
              <Label htmlFor="cloud-url">Supabase project URL</Label>
              <Input id="cloud-url" value={cloudUrl} onChange={(e) => setCloudUrl(e.target.value)}
                placeholder="https://xxxx.supabase.co" required />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="cloud-key">Anon (public) key</Label>
              <Input id="cloud-key" value={cloudKey} onChange={(e) => setCloudKey(e.target.value)} required />
            </div>
            <Button type="submit" className="w-full gap-2">
              <Cloud className="h-4 w-4" />
              Connect
            </Button>
          </form>
        ) : (
          <div className="space-y-3">
            <Button type="button" className="w-full gap-2" disabled={busy !== null}
              onClick={() => void startGoogle("owner")}>
              <GoogleMark />
              <Briefcase className="h-4 w-4" />
              {busy === "owner" ? "Opening Google…" : "Owner sign-in with Google"}
            </Button>
            <Button type="button" variant="outline" className="w-full gap-2" disabled={busy !== null}
              onClick={() => void startGoogle("employee")}>
              <GoogleMark />
              <UserRound className="h-4 w-4" />
              {busy === "employee" ? "Opening Google…" : "Employee sign-in with Google"}
            </Button>
            <p className="text-xs text-slate-500">
              Both use your Google account. Only emails on the ArkaTasks access list get in;
              the owner adds employees by Gmail in Employees.
            </p>
          </div>
        )}
      </div>
    </div>
  );
}
