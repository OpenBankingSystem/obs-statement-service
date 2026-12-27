package ua.obs.statement.interfaces.kafka;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.integration.accountwire.AccountDayBalanceEvent;
import ua.obs.statement.integration.paymentwire.AccountOperationEvent;
import ua.obs.statement.interfaces.wire.StatementProtoMapper;

/** Decodes UTF-8 protobuf JSON values. Unknown fields are ignored so producers can extend first. */
final class StatementEventDecoder {
    record Result<T>(T value, String rejection) {
        static <T> Result<T> accepted(T value) { return new Result<>(value, null); }

        static <T> Result<T> rejected(String code) { return new Result<>(null, code); }
    }

    private final JsonFormat.Parser parser = JsonFormat.parser().ignoringUnknownFields();
    private final int maxRecordBytes;

    StatementEventDecoder(int maxRecordBytes) {
        if (maxRecordBytes < 1024 || maxRecordBytes > 1_048_576) throw new IllegalArgumentException("Record limit must be 1 KiB..1 MiB");
        this.maxRecordBytes = maxRecordBytes;
    }

    Result<AccountOperation> operation(byte[] value) {
        return decode(value, AccountOperationEvent.newBuilder(), message -> StatementProtoMapper.operation((AccountOperationEvent) message));
    }

    Result<DayBalance> balance(byte[] value) {
        return decode(value, AccountDayBalanceEvent.newBuilder(), message -> StatementProtoMapper.balance((AccountDayBalanceEvent) message));
    }

    private <T> Result<T> decode(byte[] value, Message.Builder builder, Function<Message, T> mapper) {
        if (value == null || value.length == 0) return Result.rejected("EMPTY_RECORD");
        if (value.length > maxRecordBytes) return Result.rejected("RECORD_TOO_LARGE");
        String json;
        try {
            json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(value)).toString();
        } catch (CharacterCodingException exception) {
            return Result.rejected("INVALID_ENCODING");
        }
        try {
            parser.merge(json, builder);
        } catch (InvalidProtocolBufferException | IllegalArgumentException exception) {
            return Result.rejected("INVALID_JSON");
        }
        try {
            return Result.accepted(mapper.apply(builder.build()));
        } catch (PostingRejected rejection) {
            return Result.rejected(rejection.code());
        }
    }
}
