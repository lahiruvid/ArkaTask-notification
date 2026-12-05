"use client";

import { useState } from "react";
import { Building2, CheckCircle2, LogOut, MessageCircle } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { EmployeeApartment, EmployeeHome } from "@/lib/auth";
import { formatDate } from "@/lib/utils";
import { toWhatsAppPhone } from "@/lib/whatsapp";
import { requestMarkClean } from "@/components/employee/employee-api";

/** wa.me link with the "I have cleaned this place" text. No number -> WhatsApp asks for a contact. */
function cleanedMessageUrl(home: EmployeeHome, place: EmployeeApartment, date: string): string {
  const text =
    `I have cleaned this place: ${place.name}` +
    (date ? ` (${formatDate(date)})` : "") +
    `. ${home.name}. Photos follow.`;
  const phone = toWhatsAppPhone(home.notifyWhatsapp);
  return `https://wa.me/${phone ?? ""}?text=${encodeURIComponent(text)}`;
}

export function EmployeeTiles({
  home,
  onSignOut,
}: {
  home: EmployeeHome;
  onSignOut: () => void;
}) {
  const [which, setWhich] = useState<"today" | "tomorrow">("today");
  const [cleaned, setCleaned] = useState<Record<string, boolean>>({});
  const [error, setError] = useState<string | null>(null);

  const date = which === "today" ? home.todayDate : home.tomorrowDate;
  const apartments = which === "today" ? home.today : home.tomorrow;

  // The tile is a link to WhatsApp, so the phone opens it straight from the tap
  // (no pop-up blocker). The clean is recorded in the same tap; keepalive lets the
  // request finish while WhatsApp is in front.
  const record = (place: EmployeeApartment) => {
    const key = `${date}:${place.apartmentId}`;
    setError(null);
    setCleaned((current) => ({ ...current, [key]: true }));
    requestMarkClean(place.apartmentId, date).catch((e: unknown) => {
      setCleaned((current) => ({ ...current, [key]: false }));
      setError(e instanceof Error ? e.message : "Could not mark this apartment clean.");
    });
  };

  return (
    <div className="min-h-screen bg-slate-50">
      <div className="mx-auto flex min-h-screen w-full max-w-lg flex-col px-4 py-6">
        <header className="flex items-start justify-between gap-3">
          <div>
            <p className="text-xs font-semibold uppercase tracking-wider text-slate-400">
              {which === "today" ? "Today" : "Tomorrow"}
            </p>
            <h1 className="mt-1 text-2xl font-black tracking-tight text-slate-900">
              {home.name}
            </h1>
            <p className="mt-1 text-sm text-slate-500">{date ? formatDate(date) : ""}</p>
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="gap-1.5 shrink-0"
            onClick={onSignOut}
          >
            <LogOut className="h-3.5 w-3.5" />
            Sign out
          </Button>
        </header>

        <div className="mt-5 grid grid-cols-2 gap-2">
          <Button
            type="button"
            variant={which === "today" ? "default" : "outline"}
            onClick={() => setWhich("today")}
          >
            Today ({home.today.length})
          </Button>
          <Button
            type="button"
            variant={which === "tomorrow" ? "default" : "outline"}
            onClick={() => setWhich("tomorrow")}
          >
            Tomorrow ({home.tomorrow.length})
          </Button>
        </div>

        <p className="mt-4 text-xs text-slate-500">
          Tap a place when it is clean. It is marked clean and WhatsApp opens so you can
          send the photos.
        </p>

        {error ? (
          <p className="mt-3 text-sm text-red-600" role="alert">
            {error}
          </p>
        ) : null}

        <section className="mt-4 flex-1" aria-label="Apartments to clean">
          {apartments.length === 0 ? (
            <div className="rounded-xl border bg-white px-4 py-10 text-center text-sm text-slate-500 shadow-sm">
              No apartments to clean {which}.
            </div>
          ) : (
            <ul className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {apartments.map((place) => {
                const done = !!cleaned[`${date}:${place.apartmentId}`];
                return (
                  <li key={place.apartmentId}>
                    <a
                      href={cleanedMessageUrl(home, place, date)}
                      target="_blank"
                      rel="noopener noreferrer"
                      onClick={() => record(place)}
                      className={
                        done
                          ? "flex w-full items-center gap-3 rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-left shadow-sm"
                          : "flex w-full items-center gap-3 rounded-xl border bg-white p-4 text-left shadow-sm active:bg-slate-50"
                      }
                    >
                      <span
                        className={
                          done
                            ? "flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-emerald-100 text-emerald-700"
                            : "flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-orange-50 text-orange-600"
                        }
                      >
                        {done ? <CheckCircle2 className="h-5 w-5" /> : <Building2 className="h-5 w-5" />}
                      </span>
                      <span className="flex-1 font-semibold text-slate-900">{place.name}</span>
                      <MessageCircle className="h-4 w-4 text-slate-400" aria-hidden />
                    </a>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
