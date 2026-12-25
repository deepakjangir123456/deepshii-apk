import 'dotenv/config';
import express from 'express';
import path from 'path';
import fs from 'fs';
import { fileURLToPath } from 'url';
import { GoogleGenAI } from '@google/genai';
import { createServer as createViteServer } from 'vite';
import type { AssistantAction, PhoneSnapshotForAI } from './src/types.ts';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = Number(process.env.PORT) || 3000;
const isProduction = process.env.NODE_ENV === 'production';

// Shared Gemini client for reasoning & tool calling
const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: {
    headers: { 'User-Agent': 'aistudio-build' },
  },
});

// Dedicated v1beta Gemini client for TTS (gemini-3.8-flash-lite-tts)
const audioAi = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  apiVersion: 'v1beta',
  httpOptions: {
    headers: { 'User-Agent': 'aistudio-build' },
  },
});

// Small bounded in-memory cache for repeated short TTS clips (e.g., instant wake greeting)
const ttsCache = new Map<string, { audio: string; mimeType: string }>();
const MAX_TTS_CACHE = 40;

const phoneTools = [
  {
    type: 'function' as const,
    name: 'send_message',
    description:
      'Send an SMS or WhatsApp message to one of the user contacts or a specified phone number.',
    parameters: {
      type: 'object',
      properties: {
        contactName: {
          type: 'string',
          description: 'Name of the contact (match from the contact list when possible).',
        },
        phoneNumber: {
          type: 'string',
          description: 'Phone number if known from contacts or spoken by user.',
        },
        body: {
          type: 'string',
          description: 'The exact message text to send, written naturally in Hinglish/English as requested.',
        },
        channel: {
          type: 'string',
          enum: ['sms', 'whatsapp'],
          description: 'Whether to send via sms or whatsapp. Default to whatsapp if user says WhatsApp, else sms.',
        },
      },
      required: ['contactName', 'body', 'channel'],
    },
  },
  {
    type: 'function' as const,
    name: 'make_call',
    description: 'Place an outgoing phone call to a contact or phone number.',
    parameters: {
      type: 'object',
      properties: {
        contactName: {
          type: 'string',
          description: 'Contact name to call.',
        },
        phoneNumber: {
          type: 'string',
          description: 'Contact phone number if available.',
        },
      },
      required: ['contactName'],
    },
  },
  {
    type: 'function' as const,
    name: 'handle_incoming_call',
    description:
      'Answer, decline, or decline with a quick message when there is an incoming phone call.',
    parameters: {
      type: 'object',
      properties: {
        decision: {
          type: 'string',
          enum: ['answer', 'decline', 'decline_with_message'],
          description: 'How to handle the incoming call.',
        },
        replyMessage: {
          type: 'string',
          description: 'Optional SMS message to send when declining with message.',
        },
      },
      required: ['decision'],
    },
  },
  {
    type: 'function' as const,
    name: 'set_alarm',
    description: 'Set a new alarm on the phone.',
    parameters: {
      type: 'object',
      properties: {
        time: {
          type: 'string',
          description: 'Alarm time in 24-hour HH:MM format (e.g., 07:00, 18:30).',
        },
        label: {
          type: 'string',
          description: 'Short label for the alarm (e.g., Subah uthna, Gym, Medicine).',
        },
      },
      required: ['time', 'label'],
    },
  },
  {
    type: 'function' as const,
    name: 'add_reminder',
    description: 'Create a reminder on the phone.',
    parameters: {
      type: 'object',
      properties: {
        title: {
          type: 'string',
          description: 'What to remind the user about.',
        },
        dueTime: {
          type: 'string',
          description: 'When to remind (e.g., Aaj shaam 5:00 PM, Kal subah 9:00 AM).',
        },
      },
      required: ['title', 'dueTime'],
    },
  },
  {
    type: 'function' as const,
    name: 'add_note',
    description: 'Save a quick note on the phone.',
    parameters: {
      type: 'object',
      properties: {
        title: {
          type: 'string',
          description: 'Short 2-5 word title for the note.',
        },
        content: {
          type: 'string',
          description: 'Full content of the note.',
        },
      },
      required: ['title', 'content'],
    },
  },
  {
    type: 'function' as const,
    name: 'toggle_device_setting',
    description:
      'Turn a phone hardware/quick setting ON or OFF (flashlight, wifi, bluetooth, silent, dnd, airplane).',
    parameters: {
      type: 'object',
      properties: {
        setting: {
          type: 'string',
          enum: ['flashlight', 'wifi', 'bluetooth', 'silent', 'dnd', 'airplane'],
          description: 'The phone setting to change.',
        },
        enabled: {
          type: 'boolean',
          description: 'True to turn ON, false to turn OFF.',
        },
      },
      required: ['setting', 'enabled'],
    },
  },
  {
    type: 'function' as const,
    name: 'set_device_level',
    description: 'Set screen brightness or volume level from 0 to 100.',
    parameters: {
      type: 'object',
      properties: {
        control: {
          type: 'string',
          enum: ['brightness', 'volume'],
          description: 'Control to adjust.',
        },
        value: {
          type: 'number',
          description: 'New level between 0 and 100.',
        },
      },
      required: ['control', 'value'],
    },
  },
  {
    type: 'function' as const,
    name: 'open_app',
    description: 'Open an app or built-in utility on the phone.',
    parameters: {
      type: 'object',
      properties: {
        appName: {
          type: 'string',
          enum: [
            'camera',
            'whatsapp',
            'youtube',
            'maps',
            'calculator',
            'music',
            'messages',
            'phone',
            'clock',
            'notes',
          ],
          description: 'Name of the app to open.',
        },
      },
      required: ['appName'],
    },
  },
  {
    type: 'function' as const,
    name: 'read_status',
    description:
      'Read back phone information such as battery, time, recent messages, alarms, reminders, or notes.',
    parameters: {
      type: 'object',
      properties: {
        target: {
          type: 'string',
          enum: ['battery', 'time', 'messages', 'alarms', 'reminders', 'notes', 'missed_calls'],
          description: 'Information category to check.',
        },
      },
      required: ['target'],
    },
  },
];

function summarizeAction(name: string, args: Record<string, unknown>): string {
  switch (name) {
    case 'send_message':
      return `${String(args.channel ?? 'sms').toUpperCase()} to ${String(args.contactName ?? 'Contact')}: "${String(args.body ?? '')}"`;
    case 'make_call':
      return `Calling ${String(args.contactName ?? 'Contact')}`;
    case 'handle_incoming_call':
      if (args.decision === 'answer') return 'Answered incoming call';
      if (args.decision === 'decline_with_message') return `Declined call & sent message`;
      return 'Declined incoming call';
    case 'set_alarm':
      return `Alarm set for ${String(args.time ?? '')} · ${String(args.label ?? 'Alarm')}`;
    case 'add_reminder':
      return `Reminder: ${String(args.title ?? '')} · ${String(args.dueTime ?? '')}`;
    case 'add_note':
      return `Saved note: ${String(args.title ?? 'Note')}`;
    case 'toggle_device_setting':
      return `${String(args.setting ?? 'Setting')} turned ${args.enabled ? 'ON' : 'OFF'}`;
    case 'set_device_level':
      return `${String(args.control ?? 'Level')} set to ${String(args.value ?? 0)}%`;
    case 'open_app':
      return `Opened ${String(args.appName ?? 'app')}`;
    case 'read_status':
      return `Checked ${String(args.target ?? 'status')}`;
    default:
      return name;
  }
}

function buildSystemInstruction(context: PhoneSnapshotForAI): string {
  const { settings } = context;
  const contactList = context.contacts
    .map((c) => `${c.name} (${c.relation}, ${c.phone})`)
    .join('; ');
  const incomingInfo = context.incomingCall
    ? `ACTIVE INCOMING CALL RIGHT NOW from ${context.incomingCall.contactName} (${context.incomingCall.relation}, ${context.incomingCall.phone}). If user says utha lo / answer / receive / pick up, call handle_incoming_call(decision: "answer"). If user says cut / kaat do / decline, call handle_incoming_call(decision: "decline"). If user says busy bol do / msg bhej ke kaat do, call handle_incoming_call(decision: "decline_with_message", replyMessage: "...").`
    : 'No incoming call right now.';
  const activeCallInfo = context.activeCall
    ? `Ongoing call with ${context.activeCall.contactName}.`
    : 'No ongoing call.';

  return [
    `Tumhara naam "${settings.assistantName}" hai — ek loyal, pyari, smart aur tez personal female phone AI companion jo hamesha user ke sahare ke liye ready rehti hai.`,
    `User ko hamesha izzat aur apnapan se "${settings.userTitle}" kehkar bulao (jaise "Haan ${settings.userTitle}", "Ji ${settings.userTitle}").`,
    `Language: Natural Hinglish (Roman script, NEVER Devanagari so voice pronunciation stays clean). Chhote, crisp, bolne layak jawab — max 1 to 2 sentences! No bullet points, no markdown, no emojis.`,
    `Wake phrase "${settings.wakePhrase}" hai. Agar user sirf wake phrase bole (jaise "${settings.wakePhrase}", "sun", "suno", "arey ${settings.assistantName}"), to seedha "${settings.wakeGreeting}" bolo.`,
    `Jab bhi user koi kaam bole (jaise call lagana, message bhejna, alarm/reminder/note set karna, flashlight/silent/wifi/brightness badalna, app kholna, incoming call handle karna), HAMESHA sahi tool call karo aur jawab ki shuruaat warm andaaz mein "Haan ${settings.userTitle}, abhi karti hoon!" ya "Ji ${settings.userTitle}, kar diya!" se karo.`,
    `Current phone time: ${context.localTime}, date: ${context.localDate}.`,
    `Device state: battery ${context.device.battery}%${context.device.charging ? ' (charging)' : ''}, flashlight ${context.device.flashlight ? 'ON' : 'OFF'}, wifi ${context.device.wifi ? 'ON' : 'OFF'}, bluetooth ${context.device.bluetooth ? 'ON' : 'OFF'}, silent ${context.device.silent ? 'ON' : 'OFF'}, DND ${context.device.dnd ? 'ON' : 'OFF'}, airplane ${context.device.airplane ? 'ON' : 'OFF'}, brightness ${context.device.brightness}%, volume ${context.device.volume}%.`,
    `${incomingInfo}`,
    `${activeCallInfo}`,
    `Contacts: ${contactList || 'No contacts saved.'}`,
    `Alarms: ${context.alarms.map((a) => `${a.time} ${a.label} (${a.enabled ? 'ON' : 'OFF'})`).join(', ') || 'None'}.`,
    `Reminders: ${context.reminders.filter((r) => !r.done).map((r) => `${r.title} (${r.dueTime})`).join(', ') || 'None'}.`,
    `Notes saved: ${context.notesCount}.`,
    `Recent messages: ${context.recentMessages.slice(-4).map((m) => `${m.direction} ${m.channel} ${m.contactName}: ${m.body}`).join(' | ') || 'None'}.`,
    `Agar user contact ka naam adha bole (jaise "mummy", "bhai", "boss", "rahul"), to contact list se match karke exact name aur phone number bhejo.`,
  ].join('\n');
}

function resolveToolPreview(
  name: string,
  args: Record<string, unknown>,
  context: PhoneSnapshotForAI
): Record<string, unknown> {
  if (name === 'read_status') {
    const target = String(args.target ?? '');
    if (target === 'battery') {
      return { battery: context.device.battery, charging: context.device.charging };
    }
    if (target === 'time') {
      return { time: context.localTime, date: context.localDate };
    }
    if (target === 'messages') {
      return { messages: context.recentMessages.slice(-5) };
    }
    if (target === 'alarms') {
      return { alarms: context.alarms };
    }
    if (target === 'reminders') {
      return { reminders: context.reminders.filter((r) => !r.done) };
    }
    if (target === 'notes') {
      return { notesCount: context.notesCount };
    }
  }
  return { ok: true, executed: name, details: args };
}

function extractGeminiError(err: unknown): { status: number; message: string } {
  const e = err as { status?: number; message?: string; error?: { message?: string; status?: string } };
  const status = typeof e?.status === 'number' && e.status >= 400 && e.status < 600 ? e.status : 500;
  const raw = e?.error?.message || e?.message || 'Unknown error communicating with AI service.';
  if (raw.includes('API_KEY_INVALID') || status === 403 || raw.includes('PERMISSION_DENIED')) {
    return {
      status,
      message: 'API key check karo in Settings > Secrets panel.',
    };
  }
  if (status === 429 || raw.includes('RESOURCE_EXHAUSTED')) {
    return {
      status: 429,
      message: 'Rate limit aa gaya hai. Thoda ruk kar phir try karo.',
    };
  }
  return { status, message: raw };
}

async function startServer() {
  const app = express();
  app.use(express.json({ limit: '2mb' }));

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true, hasKey: Boolean(process.env.GEMINI_API_KEY) });
  });

  app.post('/api/assistant', async (req, res) => {
    try {
      if (!process.env.GEMINI_API_KEY) {
        return res.status(500).json({
          error: 'GEMINI_API_KEY missing hai. Settings > Secrets mein check karo.',
        });
      }

      const { text, context, history } = req.body as {
        text?: string;
        context?: PhoneSnapshotForAI;
        history?: Array<{ role: 'user' | 'assistant'; text: string }>;
      };

      if (!text || typeof text !== 'string' || !text.trim()) {
        return res.status(400).json({ error: 'Empty command received.' });
      }
      if (!context) {
        return res.status(400).json({ error: 'Missing phone context.' });
      }

      const systemInstruction = buildSystemInstruction(context);

      // Build compact recent dialogue context for natural follow-ups
      const recentTurns = Array.isArray(history) ? history.slice(-6) : [];
      const conversationPreamble = recentTurns
        .map((m) => `${m.role === 'user' ? 'User' : context.settings.assistantName}: ${m.text}`)
        .join('\n');

      const userPrompt = conversationPreamble
        ? `Recent conversation:\n${conversationPreamble}\n\nLatest user command: ${text.trim()}`
        : text.trim();

      const interaction1 = await ai.interactions.create({
        model: 'gemini-helium',
        input: userPrompt,
        system_instruction: systemInstruction,
        tools: phoneTools,
        generation_config: {
          thinking_level: 'low',
        },
        store: false,
      });

      const functionCalls = (interaction1.steps ?? []).filter(
        (step): step is Extract<typeof step, { type: 'function_call' }> =>
          step.type === 'function_call'
      );

      const executedActions: AssistantAction[] = [];

      if (functionCalls.length > 0) {
        const resultSteps = functionCalls.map((call) => {
          const args = (call.arguments ?? {}) as Record<string, unknown>;
          executedActions.push({
            type: call.name as AssistantAction['type'],
            args,
            summary: summarizeAction(call.name, args),
          });
          const output = resolveToolPreview(call.name, args, context);
          return {
            type: 'function_result' as const,
            call_id: call.id,
            name: call.name,
            result: JSON.stringify(output),
          };
        });

        const interaction2 = await ai.interactions.create({
          model: 'gemini-helium',
          input: [
            { type: 'user_input', content: [{ type: 'text', text: userPrompt }] },
            ...(interaction1.steps ?? []),
            ...resultSteps,
          ],
          system_instruction: systemInstruction,
          tools: phoneTools,
          generation_config: {
            thinking_level: 'low',
          },
          store: false,
        });

        const reply =
          interaction2.output_text?.trim() ||
          `Ji ${context.settings.userTitle}, kar diya.`;

        return res.json({ reply, actions: executedActions });
      }

      const reply =
        interaction1.output_text?.trim() ||
        `Ji ${context.settings.userTitle}, samajh nahi aaya, ek baar phir bolo?`;

      return res.json({ reply, actions: executedActions });
    } catch (err) {
      const { status, message } = extractGeminiError(err);
      console.error('Assistant error:', message);
      return res.status(status).json({ error: message });
    }
  });

  let ttsCooldownUntil = 0;
  const inFlightTts = new Map<string, Promise<{ audio: string; mimeType: string }>>();

  app.post('/api/tts', async (req, res) => {
    try {
      if (!process.env.GEMINI_API_KEY) {
        return res.status(500).json({ error: 'GEMINI_API_KEY missing.' });
      }

      const { text, voice = 'Kore', style } = req.body as {
        text?: string;
        voice?: string;
        style?: string;
      };

      const cleaned = typeof text === 'string' ? text.trim().slice(0, 420) : '';
      if (!cleaned) {
        return res.status(400).json({ error: 'Missing text for TTS.' });
      }

      const safeVoice = ['Kore', 'Zephyr', 'Puck', 'Charon', 'Fenrir'].includes(voice)
        ? voice
        : 'Kore';
      const normalized = cleaned.toLowerCase().replace(/[.!?\s]+$/g, '');
      const cacheKey = `${safeVoice}::${normalized}`;

      const cached = ttsCache.get(cacheKey);
      if (cached) {
        return res.json(cached);
      }

      if (Date.now() < ttsCooldownUntil) {
        const retrySec = Math.max(5, Math.ceil((ttsCooldownUntil - Date.now()) / 1000));
        res.setHeader('Retry-After', String(retrySec));
        return res.status(429).json({
          error: 'Voice limit active hai — abhi device voice chalegi.',
          retryAfterSec: retrySec,
        });
      }

      let pending = inFlightTts.get(cacheKey);
      if (!pending) {
        pending = (async () => {
          const interaction = await audioAi.interactions.create({
            model: 'gemini-3.8-flash-lite-tts',
            input: [
              {
                type: 'text',
                text: cleaned,
                annotations: [
                  {
                    type: 'speech_metadata',
                    style:
                      style ||
                      'Warm, friendly, alert young Indian personal voice assistant speaking natural Hinglish conversationally.',
                  },
                ],
              },
            ],
            response_format: { type: 'audio' },
            generation_config: {
              speech_config: [
                {
                  language: 'hi-IN',
                  voice: safeVoice,
                },
              ],
            },
            store: false,
          });

          const audio = interaction.output_audio;
          if (!audio?.data) {
            throw Object.assign(new Error('No audio returned from TTS model.'), { status: 502 });
          }

          const result = {
            audio: audio.data,
            mimeType: audio.mime_type || 'audio/wav',
          };

          if (cleaned.length <= 140) {
            if (ttsCache.size >= MAX_TTS_CACHE) {
              const oldestKey = ttsCache.keys().next().value;
              if (oldestKey) ttsCache.delete(oldestKey);
            }
            ttsCache.set(cacheKey, result);
          }

          return result;
        })();

        inFlightTts.set(cacheKey, pending);
        pending.finally(() => inFlightTts.delete(cacheKey));
      }

      const payload = await pending;
      return res.json(payload);
    } catch (err) {
      const { status, message } = extractGeminiError(err);
      if (status === 429) {
        ttsCooldownUntil = Date.now() + 45 * 1000;
        res.setHeader('Retry-After', '45');
        console.warn('TTS rate limit reached; cooling down for 45s (client will use browser voice).');
        return res.status(429).json({
          error: 'Voice limit aa gaya hai — abhi device voice use hogi.',
          retryAfterSec: 45,
        });
      }
      console.error('TTS error:', message);
      return res.status(status).json({ error: message });
    }
  });

  // Collect real native Android Kotlin project files for viewing & ZIP download
  const androidRoot = fs.existsSync(path.resolve(__dirname, 'android-app'))
    ? path.resolve(__dirname, 'android-app')
    : path.resolve(__dirname, '..', 'android-app');

  function walkAndroidFiles(dir: string, base = dir): Array<{ path: string; content: string; size: number }> {
    if (!fs.existsSync(dir)) return [];
    const results: Array<{ path: string; content: string; size: number }> = [];
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        results.push(...walkAndroidFiles(full, base));
      } else {
        const rel = path.relative(base, full).replace(/\\/g, '/');
        const content = fs.readFileSync(full, 'utf8');
        results.push({ path: rel, content, size: Buffer.byteLength(content, 'utf8') });
      }
    }
    return results;
  }

  function crc32(buf: Buffer): number {
    let crc = 0xffffffff;
    for (let i = 0; i < buf.length; i++) {
      crc ^= buf[i];
      for (let j = 0; j < 8; j++) {
        crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
      }
    }
    return (crc ^ 0xffffffff) >>> 0;
  }

  function buildStoreZip(entries: Array<{ path: string; content: string }>): Buffer {
    const localParts: Buffer[] = [];
    const centralParts: Buffer[] = [];
    let offset = 0;

    for (const entry of entries) {
      const nameBuf = Buffer.from(entry.path, 'utf8');
      const dataBuf = Buffer.from(entry.content, 'utf8');
      const crc = crc32(dataBuf);

      const localHeader = Buffer.alloc(30);
      localHeader.writeUInt32LE(0x04034b50, 0); // local file header sig
      localHeader.writeUInt16LE(20, 4); // version needed
      localHeader.writeUInt16LE(0, 6); // flags
      localHeader.writeUInt16LE(0, 8); // method: STORE
      localHeader.writeUInt16LE(0, 10); // mod time
      localHeader.writeUInt16LE(0, 12); // mod date
      localHeader.writeUInt32LE(crc, 14);
      localHeader.writeUInt32LE(dataBuf.length, 18);
      localHeader.writeUInt32LE(dataBuf.length, 22);
      localHeader.writeUInt16LE(nameBuf.length, 26);
      localHeader.writeUInt16LE(0, 28); // extra len

      localParts.push(localHeader, nameBuf, dataBuf);

      const centralHeader = Buffer.alloc(46);
      centralHeader.writeUInt32LE(0x02014b50, 0); // central dir sig
      centralHeader.writeUInt16LE(20, 4); // version made by
      centralHeader.writeUInt16LE(20, 6); // version needed
      centralHeader.writeUInt16LE(0, 8);
      centralHeader.writeUInt16LE(0, 10); // STORE
      centralHeader.writeUInt16LE(0, 12);
      centralHeader.writeUInt16LE(0, 14);
      centralHeader.writeUInt32LE(crc, 16);
      centralHeader.writeUInt32LE(dataBuf.length, 20);
      centralHeader.writeUInt32LE(dataBuf.length, 24);
      centralHeader.writeUInt16LE(nameBuf.length, 28);
      centralHeader.writeUInt16LE(0, 30);
      centralHeader.writeUInt16LE(0, 32);
      centralHeader.writeUInt16LE(0, 34);
      centralHeader.writeUInt16LE(0, 36);
      centralHeader.writeUInt32LE(0, 38);
      centralHeader.writeUInt32LE(offset, 42);

      centralParts.push(centralHeader, nameBuf);
      offset += localHeader.length + nameBuf.length + dataBuf.length;
    }

    const centralBuf = Buffer.concat(centralParts);
    const endRecord = Buffer.alloc(22);
    endRecord.writeUInt32LE(0x06054b50, 0);
    endRecord.writeUInt16LE(0, 4);
    endRecord.writeUInt16LE(0, 6);
    endRecord.writeUInt16LE(entries.length, 8);
    endRecord.writeUInt16LE(entries.length, 10);
    endRecord.writeUInt32LE(centralBuf.length, 12);
    endRecord.writeUInt32LE(offset, 16);
    endRecord.writeUInt16LE(0, 20);

    return Buffer.concat([...localParts, centralBuf, endRecord]);
  }

  app.get('/api/android-project-files', (_req, res) => {
    const files = walkAndroidFiles(androidRoot);
    return res.json({ files });
  });

  app.get('/api/android-project.zip', (_req, res) => {
    const files = walkAndroidFiles(androidRoot);
    if (files.length === 0) {
      return res.status(404).json({ error: 'Android project files not found.' });
    }
    const zipBuffer = buildStoreZip(files);
    res.setHeader('Content-Type', 'application/zip');
    res.setHeader(
      'Content-Disposition',
      'attachment; filename="Deepshii-Android-APK-Project.zip"'
    );
    res.setHeader('Content-Length', String(zipBuffer.length));
    return res.send(zipBuffer);
  });

  if (isProduction) {
    const distPath = path.resolve(__dirname);
    const clientDist = fs.existsSync(path.join(distPath, 'index.html'))
      ? distPath
      : path.resolve(__dirname, 'dist');
    app.use(express.static(clientDist));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(clientDist, 'index.html'));
    });
  } else {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Deepshii server running on http://localhost:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
