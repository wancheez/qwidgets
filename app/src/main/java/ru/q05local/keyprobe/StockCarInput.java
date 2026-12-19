package ru.q05local.keyprobe;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.KeyEvent;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Passive B216 input observer. Never injects or consumes keys and never starts recording. */
public final class StockCarInput implements AutoCloseable {
    private static final String CAR = "android.car.ICar";
    private static final String SERVICE = "android.car.input";
    private static final String INPUT = "android.car.input.ICarInput";
    private static final String LISTENER = "android.car.input.ICarInputListener";
    // Verified against the ICar / ICarInput stubs bundled in stock B216 WecarControl.
    private static final int GET_SERVICE = 12, REGISTER = 5, UNREGISTER = 6;
    private final Context context;
    private final Consumer<String> report;
    private final BiConsumer<KeyEvent, Integer> keys;
    private volatile IBinder input;

    boolean connected() {
        IBinder current = input;
        return current != null && current.isBinderAlive();
    }
    private boolean bound, closed;

    private final Binder listener = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(LISTENER);
                return true;
            }
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(LISTENER);
            KeyEvent event = data.readInt() == 0 ? null : KeyEvent.CREATOR.createFromParcel(data);
            int display = data.readInt();
            if (data.dataAvail() != 0) throw new IllegalArgumentException("Unexpected input payload");
            if (event != null) {
                synchronized (StockCarInput.this) {
                    if (!closed) {
                        keys.accept(event, display);
                    }
                }
            }
            return true; // Acknowledges callback delivery, not consumption of the key.
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            new Thread(() -> connectInput(binder), "stock-car-input").start();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            synchronized (StockCarInput.this) { input = null; }
            report.accept("[CAR_INPUT] Служба отключилась; получение событий не подтверждено.");
        }
        @Override public void onNullBinding(ComponentName name) {
            report.accept("[CAR_INPUT] Служба не вернула Binder.");
        }
        @Override public void onBindingDied(ComponentName name) {
            synchronized (StockCarInput.this) { input = null; }
            report.accept("[CAR_INPUT] Привязка потеряна; остановите и включите наблюдение снова.");
        }
    };

    public StockCarInput(Context context, Consumer<String> report, BiConsumer<KeyEvent, Integer> keys) {
        this.context = context.getApplicationContext();
        this.report = report;
        this.keys = keys;
    }

    public synchronized void start() {
        if (closed || bound) return;
        if (!"B216".equals(android.os.Build.MODEL)) {
            report.accept("[CAR_INPUT] Наблюдение доступно только для B216.");
            return;
        }
        Intent intent = new Intent(CAR).setComponent(
                new ComponentName("com.android.car", "com.android.car.CarService"));
        try {
            bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            report.accept(bound ? "[CAR_INPUT] Ожидание штатной службы; подписка ещё не подтверждена."
                    : "[CAR_INPUT] Не удалось привязаться к штатной службе.");
        } catch (RuntimeException error) {
            report.accept("[CAR_INPUT] Привязка отклонена: " + error.getClass().getSimpleName());
        }
    }

    private synchronized void connectInput(IBinder car) {
        if (closed) return;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        String stage = "car_descriptor";
        try {
            if (!CAR.equals(car.getInterfaceDescriptor())) throw new RemoteException("Unexpected car interface");
            data.writeInterfaceToken(CAR);
            data.writeString(SERVICE);
            stage = "getCarService(" + SERVICE + ")";
            if (!car.transact(GET_SERVICE, data, reply, 0)) throw new RemoteException("getCarService unsupported");
            reply.readException();
            stage = "input_binder";
            IBinder candidate = reply.readStrongBinder();
            if (candidate == null) throw new RemoteException("Input Binder is null");
            stage = "input_descriptor";
            if (!INPUT.equals(candidate.getInterfaceDescriptor())) throw new RemoteException("Unexpected input interface");
            stage = "registerKeyListener";
            subscribe(candidate, REGISTER);
            input = candidate;
            report.accept("[CAR_INPUT] Подписка принята. Доставка кнопки руля ещё не подтверждена.");
        } catch (RemoteException | RuntimeException error) {
            String detail = String.valueOf(error.getMessage()).replace('\n', ' ').replace('\r', ' ');
            report.accept("[CAR_INPUT] Подписка не подтверждена: stage=" + stage + "; "
                    + error.getClass().getSimpleName() + ": " + detail.substring(0, Math.min(240, detail.length())));
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private void subscribe(IBinder binder, int transaction) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(INPUT);
            data.writeStrongBinder(listener);
            if (!binder.transact(transaction, data, reply, 0)) throw new RemoteException("Subscription unsupported");
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    @Override public synchronized void close() {
        closed = true;
        IBinder previous = input;
        input = null;
        if (previous != null) new Thread(() -> {
            try { subscribe(previous, UNREGISTER); }
            catch (RemoteException | RuntimeException error) {
                report.accept("[CAR_INPUT] Отписка не подтверждена: " + error.getClass().getSimpleName());
            }
        }, "stock-car-input-close").start();
        if (bound) {
            context.unbindService(connection);
            bound = false;
        }
    }
}
