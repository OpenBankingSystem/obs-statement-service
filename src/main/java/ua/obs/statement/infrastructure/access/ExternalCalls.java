package ua.obs.statement.infrastructure.access;

import io.grpc.Context;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.stereotype.Component;
import ua.obs.statement.domain.StatementProblem;

/** Runs blocking gRPC calls on virtual threads while retaining tracing and gRPC cancellation context. */
@Component
public final class ExternalCalls implements DisposableBean {
    private final SimpleAsyncTaskExecutor executor;

    public ExternalCalls() {
        executor = new SimpleAsyncTaskExecutor("statement-external-");
        executor.setVirtualThreads(true);
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        executor.setTaskTerminationTimeout(2000);
        executor.setCancelRemainingTasksOnClose(true);
    }

    public <T> T call(Callable<T> operation) {
        Future<T> future = executor.submit(Context.current().wrap(operation));
        try {
            return future.get();
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new StatementProblem(StatementProblem.Kind.UNAVAILABLE, "ACCESS_SERVICE_UNAVAILABLE");
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException runtime) throw runtime;
            if (exception.getCause() instanceof Error error) throw error;
            throw new StatementProblem(StatementProblem.Kind.UNAVAILABLE, "ACCESS_SERVICE_UNAVAILABLE");
        }
    }

    @Override
    public void destroy() {
        executor.close();
    }
}
