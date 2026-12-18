using System.Data;
using System.Globalization;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.Data.SqlClient;

var builder = Host.CreateApplicationBuilder(args);
builder.Services.AddWindowsService(options => options.ServiceName = "RenderShift SQL Sync");
builder.Services.AddHostedService<SyncWorker>();

var host = builder.Build();

if (args.Contains("--init-sql", StringComparer.OrdinalIgnoreCase))
{
    var sqlConnection = builder.Configuration.GetConnectionString("SqlServer");
    if (string.IsNullOrWhiteSpace(sqlConnection))
    {
        Console.Error.WriteLine("ConnectionStrings:SqlServer is not configured.");
        return;
    }

    var scriptPath = Path.GetFullPath(
        Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "sql",
            "render_shift_test_sync.sql"));
    if (!File.Exists(scriptPath))
    {
        scriptPath = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory,
            "..", "..", "..", "..", "..", "..", "sql", "render_shift_test_sync.sql"));
    }
    if (!File.Exists(scriptPath))
    {
        Console.Error.WriteLine("Could not find sql/render_shift_test_sync.sql.");
        return;
    }

    await using var connection = new SqlConnection(sqlConnection);
    await connection.OpenAsync();
    foreach (var batch in await File.ReadAllTextAsync(scriptPath) is { } script
             ? SplitSqlBatches(script)
             : Array.Empty<string>())
    {
        await using var command = connection.CreateCommand();
        command.CommandText = batch;
        await command.ExecuteNonQueryAsync();
    }

    Console.WriteLine("RenderShiftTest SQL tables are ready.");
    return;
}

if (args.Contains("--verify-sql", StringComparer.OrdinalIgnoreCase))
{
    var sqlConnection = builder.Configuration.GetConnectionString("SqlServer");
    if (string.IsNullOrWhiteSpace(sqlConnection))
    {
        Console.Error.WriteLine("ConnectionStrings:SqlServer is not configured.");
        return;
    }

    await using var connection = new SqlConnection(sqlConnection);
    await connection.OpenAsync();
    await using var command = connection.CreateCommand();
    command.CommandText = """
        select
          (select count(*) from RenderShiftTest.SyncSnapshots) as Snapshots,
          (select count(*) from RenderShiftTest.Employees) as Employees,
          (select count(*) from RenderShiftTest.Attendance) as Attendance;
        """;
    await using var reader = await command.ExecuteReaderAsync();
    if (await reader.ReadAsync())
    {
        Console.WriteLine(
            $"Snapshots={reader.GetInt32(0)}, Employees={reader.GetInt32(1)}, Attendance={reader.GetInt32(2)}");
    }
    return;
}

await host.RunAsync();

static IEnumerable<string> SplitSqlBatches(string script)
{
    return script.Split(new[] { "\r\nGO\r\n", "\nGO\n", "\rGO\r" },
        StringSplitOptions.RemoveEmptyEntries);
}

public sealed class SyncWorker : BackgroundService
{
    private readonly IConfiguration _config;
    private readonly ILogger<SyncWorker> _logger;

    public SyncWorker(IConfiguration config, ILogger<SyncWorker> logger)
    {
        _config = config;
        _logger = logger;
    }

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        var hour = _config.GetValue("Sync:Hour", 5);
        var minute = _config.GetValue("Sync:Minute", 0);
        var pollMinutes = Math.Max(1, _config.GetValue("Sync:PollIntervalMinutes", 15));
        var lastRunDate = DateOnly.MinValue;

        while (!stoppingToken.IsCancellationRequested)
        {
            var now = DateTime.Now;
            var scheduledTimeReached = now.Hour > hour
                || (now.Hour == hour && now.Minute >= minute);
            var shouldRun = scheduledTimeReached && lastRunDate != DateOnly.FromDateTime(now);
            if (shouldRun)
            {
                if (await RunOnceAsync(stoppingToken))
                {
                    lastRunDate = DateOnly.FromDateTime(now);
                }
            }

            await Task.Delay(TimeSpan.FromMinutes(pollMinutes), stoppingToken);
        }
    }

    private async Task<bool> RunOnceAsync(CancellationToken stoppingToken)
    {
        var sqlConnection = _config.GetConnectionString("SqlServer")
            ?? Environment.GetEnvironmentVariable("ConnectionStrings__SqlServer", EnvironmentVariableTarget.User)
            ?? Environment.GetEnvironmentVariable("ConnectionStrings__SqlServer");
        var supabaseUrl = _config["Sync:SupabaseUrl"]
            ?? "https://ggodqaqjklemjkckvwad.supabase.co";
        var serviceRoleKey = _config["Sync:SupabaseServiceRoleKey"]
            ?? Environment.GetEnvironmentVariable("Sync__SupabaseServiceRoleKey", EnvironmentVariableTarget.User)
            ?? Environment.GetEnvironmentVariable("Sync__SupabaseServiceRoleKey");

        _logger.LogInformation(
            "Sync configuration: SQL={SqlConfigured}, SecretLength={SecretLength}",
            !string.IsNullOrWhiteSpace(sqlConnection),
            serviceRoleKey?.Length ?? 0);

        if (string.IsNullOrWhiteSpace(sqlConnection))
        {
            _logger.LogError("SQL Server connection string is not configured.");
            return false;
        }
        if (string.IsNullOrWhiteSpace(supabaseUrl) || string.IsNullOrWhiteSpace(serviceRoleKey))
        {
            _logger.LogError("Supabase service role key is not configured.");
            return false;
        }

        try
        {
            using var http = new HttpClient();
            http.DefaultRequestHeaders.Add("apikey", serviceRoleKey);
            http.DefaultRequestHeaders.Authorization =
                new AuthenticationHeaderValue("Bearer", serviceRoleKey);
            var schema = _config["Sync:SupabaseSchema"] ?? "rendershift_test";
            http.DefaultRequestHeaders.Add("Accept-Profile", schema);

            var table = _config["Sync:SupabaseTable"] ?? "rendershift_cloud_data_test";
            var response = await http.GetAsync(
                $"{supabaseUrl}/rest/v1/{table}?select=user_id,payload,updated_at",
                stoppingToken);
            var body = await response.Content.ReadAsStringAsync(stoppingToken);
            if (!response.IsSuccessStatusCode)
            {
                _logger.LogWarning("Supabase returned HTTP {Status}: {Body}", (int)response.StatusCode, body);
                return false;
            }

            using var document = JsonDocument.Parse(body);
            foreach (var row in document.RootElement.EnumerateArray())
            {
                var userId = row.GetProperty("user_id").GetString();
                var updatedAt = row.GetProperty("updated_at").GetDateTimeOffset();
                var payload = row.GetProperty("payload").GetRawText();
                if (string.IsNullOrWhiteSpace(userId))
                    continue;

                await StoreSnapshotAsync(sqlConnection, userId, updatedAt, payload, stoppingToken);
            }

            _logger.LogInformation("SQL synchronization completed.");
            return true;
        }
        catch (Exception error)
        {
            _logger.LogError(error, "SQL synchronization failed.");
            return false;
        }
    }

    private static async Task StoreSnapshotAsync(
        string sqlConnection,
        string userId,
        DateTimeOffset supabaseUpdatedAt,
        string payload,
        CancellationToken stoppingToken)
    {
        await using var connection = new SqlConnection(sqlConnection);
        await connection.OpenAsync(stoppingToken);
        await using var transaction = (SqlTransaction)await connection.BeginTransactionAsync(stoppingToken);

        await UpsertSnapshotAsync(connection, transaction, userId, supabaseUpdatedAt, payload, stoppingToken);

        using var payloadDocument = JsonDocument.Parse(payload);
        var root = payloadDocument.RootElement;

        if (root.TryGetProperty("employees", out var employees))
        {
            foreach (var employee in employees.EnumerateArray())
            {
                var employeeId = employee.TryGetProperty("id", out var id)
                    ? id.GetString() ?? "UNKNOWN"
                    : "UNKNOWN";
                await UpsertEmployeeAsync(connection, transaction, userId, employeeId, employee, stoppingToken);
            }
        }

        if (root.TryGetProperty("attendance", out var attendance))
        {
            foreach (var record in attendance.EnumerateArray())
            {
                var date = record.TryGetProperty("date", out var dateValue)
                    ? dateValue.GetString()
                    : null;
                if (!DateOnly.TryParseExact(date, "yyyy-MM-dd", CultureInfo.InvariantCulture,
                        DateTimeStyles.None, out var attendanceDate))
                    continue;

                await UpsertAttendanceAsync(connection, transaction, userId, attendanceDate, record, stoppingToken);
            }
        }

        await transaction.CommitAsync(stoppingToken);
    }

    private static async Task UpsertSnapshotAsync(
        SqlConnection connection,
        SqlTransaction transaction,
        string userId,
        DateTimeOffset updatedAt,
        string payload,
        CancellationToken stoppingToken)
    {
        await using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = """
            merge RenderShiftTest.SyncSnapshots as target
            using (select @UserId as UserId, @UpdatedAt as SupabaseUpdatedAt, @Payload as Payload) as source
            on target.UserId = source.UserId
            when matched then update set
              SupabaseUpdatedAt = source.SupabaseUpdatedAt,
              Payload = source.Payload,
              LastSyncedAt = sysdatetime()
            when not matched then insert (UserId, SupabaseUpdatedAt, Payload)
            values (source.UserId, source.SupabaseUpdatedAt, source.Payload);
            """;
        command.Parameters.Add(new SqlParameter("@UserId", SqlDbType.VarChar, 36) { Value = userId });
        command.Parameters.Add(new SqlParameter("@UpdatedAt", SqlDbType.DateTimeOffset) { Value = updatedAt });
        command.Parameters.Add(new SqlParameter("@Payload", SqlDbType.NVarChar, -1) { Value = payload });
        await command.ExecuteNonQueryAsync(stoppingToken);
    }

    private static async Task UpsertEmployeeAsync(
        SqlConnection connection,
        SqlTransaction transaction,
        string userId,
        string employeeId,
        JsonElement employee,
        CancellationToken stoppingToken)
    {
        string? code = GetString(employee, "code");
        string name = GetString(employee, "name") ?? employeeId;
        string? job = GetString(employee, "job");
        string? department = GetString(employee, "department");
        decimal? wage = GetDecimal(employee, "wage");
        DateOnly? startDate = GetDate(employee, "startDate");
        bool active = !employee.TryGetProperty("active", out var activeValue) || activeValue.GetBoolean();

        await using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = """
            merge RenderShiftTest.Employees as target
            using (select @SourceUserId as SourceUserId, @EmployeeId as EmployeeId) as source
            on target.SourceUserId = source.SourceUserId and target.EmployeeId = source.EmployeeId
            when matched then update set
              EmployeeCode=@Code, EmployeeName=@Name, JobTitle=@Job, Department=@Department,
              DailyWage=@Wage, StartDate=@StartDate, Active=@Active, UpdatedAt=sysdatetime()
            when not matched then insert
              (SourceUserId, EmployeeId, EmployeeCode, EmployeeName, JobTitle, Department,
               DailyWage, StartDate, Active)
            values
              (@SourceUserId, @EmployeeId, @Code, @Name, @Job, @Department,
               @Wage, @StartDate, @Active);
            """;
        command.Parameters.Add(new SqlParameter("@SourceUserId", SqlDbType.VarChar, 36) { Value = userId });
        command.Parameters.Add(new SqlParameter("@EmployeeId", SqlDbType.NVarChar, 100) { Value = employeeId });
        command.Parameters.Add(new SqlParameter("@Code", SqlDbType.NVarChar, 100) { Value = (object?)code ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@Name", SqlDbType.NVarChar, 300) { Value = name });
        command.Parameters.Add(new SqlParameter("@Job", SqlDbType.NVarChar, 300) { Value = (object?)job ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@Department", SqlDbType.NVarChar, 300) { Value = (object?)department ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@Wage", SqlDbType.Decimal) { Precision = 18, Scale = 2, Value = (object?)wage ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@StartDate", SqlDbType.Date) { Value = (object?)startDate ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@Active", SqlDbType.Bit) { Value = active });
        await command.ExecuteNonQueryAsync(stoppingToken);
    }

    private static async Task UpsertAttendanceAsync(
        SqlConnection connection,
        SqlTransaction transaction,
        string userId,
        DateOnly attendanceDate,
        JsonElement record,
        CancellationToken stoppingToken)
    {
        string employeeId = GetString(record, "employeeId") ?? "EMP-1";
        string? checkIn = GetString(record, "in");
        string? checkOut = GetString(record, "out");
        string? recordType = GetString(record, "recordType");
        string? approvalStatus = GetString(record, "approvalStatus");
        decimal? wageSnapshot = GetDecimal(record, "wageSnapshot");
        DateTimeOffset? createdAt = GetDateTimeOffset(record, "createdAt");
        DateTimeOffset? modifiedAt = GetDateTimeOffset(record, "modifiedAt");

        await using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = """
            merge RenderShiftTest.Attendance as target
            using (select @SourceUserId as SourceUserId, @AttendanceDate as AttendanceDate, @EmployeeId as EmployeeId) as source
            on target.SourceUserId=source.SourceUserId
               and target.AttendanceDate=source.AttendanceDate
               and target.EmployeeId=source.EmployeeId
            when matched then update set
              CheckInTime=@CheckIn, CheckOutTime=@CheckOut, RecordType=@RecordType,
              ApprovalStatus=@ApprovalStatus, WageSnapshot=@WageSnapshot,
              CreatedAt=@CreatedAt, ModifiedAt=@ModifiedAt, UpdatedAt=sysdatetime()
            when not matched then insert
              (SourceUserId, EmployeeId, AttendanceDate, CheckInTime, CheckOutTime,
               RecordType, ApprovalStatus, WageSnapshot, CreatedAt, ModifiedAt)
            values
              (@SourceUserId, @EmployeeId, @AttendanceDate, @CheckIn, @CheckOut,
               @RecordType, @ApprovalStatus, @WageSnapshot, @CreatedAt, @ModifiedAt);
            """;
        command.Parameters.Add(new SqlParameter("@SourceUserId", SqlDbType.VarChar, 36) { Value = userId });
        command.Parameters.Add(new SqlParameter("@EmployeeId", SqlDbType.NVarChar, 100) { Value = employeeId });
        command.Parameters.Add(new SqlParameter("@AttendanceDate", SqlDbType.Date) { Value = attendanceDate.ToDateTime(TimeOnly.MinValue) });
        command.Parameters.Add(new SqlParameter("@CheckIn", SqlDbType.NVarChar, 5) { Value = (object?)checkIn ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@CheckOut", SqlDbType.NVarChar, 5) { Value = (object?)checkOut ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@RecordType", SqlDbType.NVarChar, 100) { Value = (object?)recordType ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@ApprovalStatus", SqlDbType.NVarChar, 100) { Value = (object?)approvalStatus ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@WageSnapshot", SqlDbType.Decimal) { Precision = 18, Scale = 2, Value = (object?)wageSnapshot ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@CreatedAt", SqlDbType.DateTimeOffset) { Value = (object?)createdAt ?? DBNull.Value });
        command.Parameters.Add(new SqlParameter("@ModifiedAt", SqlDbType.DateTimeOffset) { Value = (object?)modifiedAt ?? DBNull.Value });
        await command.ExecuteNonQueryAsync(stoppingToken);
    }

    private static string? GetString(JsonElement element, string property)
        => element.TryGetProperty(property, out var value) && value.ValueKind == JsonValueKind.String
            ? value.GetString()
            : null;

    private static decimal? GetDecimal(JsonElement element, string property)
        => element.TryGetProperty(property, out var value)
           && value.ValueKind is JsonValueKind.Number
           && value.TryGetDecimal(out var decimalValue)
            ? decimalValue
            : null;

    private static DateOnly? GetDate(JsonElement element, string property)
    {
        var value = GetString(element, property);
        return DateOnly.TryParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture,
            DateTimeStyles.None, out var date)
            ? date
            : null;
    }

    private static DateTimeOffset? GetDateTimeOffset(JsonElement element, string property)
    {
        var value = GetString(element, property);
        return DateTimeOffset.TryParse(value, CultureInfo.InvariantCulture,
            DateTimeStyles.AssumeUniversal, out var date)
            ? date
            : null;
    }
}
