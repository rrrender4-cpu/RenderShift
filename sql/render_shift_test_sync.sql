if db_name() is null
begin
  throw 50000, 'Select the SQL Server database before running this script.', 1;
end;
if schema_id(N'RenderShiftTest') is null
  exec(N'create schema RenderShiftTest');

if object_id(N'RenderShiftTest.SyncSnapshots', N'U') is null
begin
  create table RenderShiftTest.SyncSnapshots (
    UserId varchar(36) not null,
    SupabaseUpdatedAt datetimeoffset not null,
    Payload nvarchar(max) not null,
    LastSyncedAt datetime2 not null default sysdatetime(),
    constraint PK_RenderShiftTest_SyncSnapshots primary key (UserId),
    constraint CK_RenderShiftTest_SyncSnapshots_Payload check (isjson(Payload) = 1)
  );
end;
if object_id(N'RenderShiftTest.Employees', N'U') is null
begin
  create table RenderShiftTest.Employees (
    EmployeeId nvarchar(100) not null,
    EmployeeCode nvarchar(100) null,
    EmployeeName nvarchar(300) not null,
    JobTitle nvarchar(300) null,
    Department nvarchar(300) null,
    DailyWage decimal(18,2) null,
    StartDate date null,
    Active bit not null default 1,
    SourceUserId varchar(36) not null,
    UpdatedAt datetime2 not null default sysdatetime(),
    constraint PK_RenderShiftTest_Employees primary key (SourceUserId, EmployeeId)
  );
end;

if object_id(N'RenderShiftTest.Attendance', N'U') is null
begin
  create table RenderShiftTest.Attendance (
    SourceUserId varchar(36) not null,
    EmployeeId nvarchar(100) not null,
    AttendanceDate date not null,
    CheckInTime nvarchar(5) null,
    CheckOutTime nvarchar(5) null,
    RecordType nvarchar(100) null,
    ApprovalStatus nvarchar(100) null,
    WageSnapshot decimal(18,2) null,
    CreatedAt datetimeoffset null,
    ModifiedAt datetimeoffset null,
    UpdatedAt datetime2 not null default sysdatetime(),
    constraint PK_RenderShiftTest_Attendance primary key (SourceUserId, AttendanceDate, EmployeeId)
  );
end;

