// Records what one process and those it started play, and nothing else on the PC: Windows' process loopback (Windows 10 2004 or newer).
// record_sound <process id> <file> <time>: raw 48 kHz, 16 bit, stereo, from <time> (100 ns, the performance counter) until its input ends.
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;

[ComImport, Guid("41D949AB-9862-444A-80F6-C261334DA5EB"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface ICompletionHandler { void ActivateCompleted(IAsyncOperation operation); }

[ComImport, Guid("72A22D78-CDE4-431D-B8CC-843A71199B6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAsyncOperation { void GetActivateResult(out int result, [MarshalAs(UnmanagedType.IUnknown)] out object found); }

[ComImport, Guid("94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAgileObject { }

[ComImport, Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAudioClient {
	void Initialize(int shareMode, uint flags, long duration, long period, ref Format format, IntPtr session);
	void GetBufferSize(out uint frames);
	void GetStreamLatency(out long latency);
	void GetCurrentPadding(out uint frames);
	void IsFormatSupported(int mode, IntPtr format, IntPtr closest);
	void GetMixFormat(out IntPtr format);
	void GetDevicePeriod(out long normal, out long least);
	void Start();
	void Stop();
	void Reset();
	void SetEventHandle(IntPtr handle);
	void GetService(ref Guid id, [MarshalAs(UnmanagedType.IUnknown)] out object service);
}

[ComImport, Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAudioCaptureClient {
	void GetBuffer(out IntPtr data, out uint frames, out uint flags, out ulong position, out ulong time);
	void ReleaseBuffer(uint frames);
	void GetNextPacketSize(out uint frames);
}

[StructLayout(LayoutKind.Sequential, Pack = 1)]
struct Format { public ushort tag, channels; public uint rate, bytesASecond; public ushort frame, bits, extra; }

[StructLayout(LayoutKind.Sequential)]
struct Activation { public int type, process, mode; }

[StructLayout(LayoutKind.Sequential)]
struct Blob { public ushort type, a, b, c; public int size; public IntPtr data; }

class Handler : ICompletionHandler, IAgileObject {
	public readonly ManualResetEvent Done = new ManualResetEvent(false);
	public void ActivateCompleted(IAsyncOperation operation) { Done.Set(); }
}

static class RecordSound {
	const int Rate = 48000, Frame = 4;

	[DllImport("Mmdevapi.dll", ExactSpelling = true, PreserveSig = false)]
	static extern void ActivateAudioInterfaceAsync([MarshalAs(UnmanagedType.LPWStr)] string device, ref Guid id, ref Blob parameters, ICompletionHandler handler, out IAsyncOperation operation);

	[MTAThread]
	static int Main(string[] args) {
		var activation = new Activation { type = 1, process = int.Parse(args[0]), mode = 0 }; // with everything it started
		IntPtr memory = Marshal.AllocHGlobal(Marshal.SizeOf(activation));
		Marshal.StructureToPtr(activation, memory, false);
		var blob = new Blob { type = 65, size = Marshal.SizeOf(activation), data = memory };
		var id = typeof(IAudioClient).GUID;
		var handler = new Handler();
		IAsyncOperation operation;
		ActivateAudioInterfaceAsync("VAD\\Process_Loopback", ref id, ref blob, handler, out operation);
		if (!handler.Done.WaitOne(10000)) throw new TimeoutException("Windows didn't open the recording.");
		int result;
		object found;
		operation.GetActivateResult(out result, out found);
		Marshal.ThrowExceptionForHR(result);
		var client = (IAudioClient) found;
		var format = new Format { tag = 1, channels = 2, rate = Rate, bytesASecond = Rate * Frame, frame = Frame, bits = 16 };
		client.Initialize(0, 0x00020000 | 0x00040000 | 0x80000000, 2000000, 0, ref format, IntPtr.Zero); // loopback, event, own format
		var ready = new AutoResetEvent(false);
		client.SetEventHandle(ready.SafeWaitHandle.DangerousGetHandle());
		var captureId = typeof(IAudioCaptureClient).GUID;
		object service;
		client.GetService(ref captureId, out service);
		var capture = (IAudioCaptureClient) service;

		bool end = false;
		new Thread(() => { while (Console.In.Read() >= 0) { } end = true; }) { IsBackground = true }.Start();
		long begin = long.Parse(args[2]), written = 0;
		using (var file = new FileStream(args[1], FileMode.Create, FileAccess.Write, FileShare.Read, 1)) { // others read it meanwhile
			client.Start();
			Console.WriteLine("recording");
			while (!end) {
				ready.WaitOne(100);
				uint frames;
				for (capture.GetNextPacketSize(out frames); frames > 0; capture.GetNextPacketSize(out frames)) {
					IntPtr data;
					uint flags;
					ulong position, time;
					capture.GetBuffer(out data, out frames, out flags, out position, out time);
					var bytes = new byte[frames * Frame];
					if ((flags & 2) == 0) Marshal.Copy(data, bytes, 0, bytes.Length); // 2: silence, whatever the memory holds
					capture.ReleaseBuffer(frames);
					long at = ((long) time - begin) * Rate / 10000000;
					if (at - written > Rate / 200) written = Silence(file, written, at); // nothing came for a while, or less than its time says
					file.Write(bytes, 0, bytes.Length);
					written += frames;
				}
			}
			client.Stop();
		}
		return 0;
	}

	static long Silence(Stream file, long from, long to) {
		var none = new byte[Frame * 4800];
		for (long left = to - from; left > 0; left -= 4800) file.Write(none, 0, (int) Math.Min(left, 4800) * Frame);
		return to;
	}
}
