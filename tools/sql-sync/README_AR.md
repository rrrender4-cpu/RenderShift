# موصل SQL Server المحلي

هذه أداة خاصة بالنسخة الاختبارية فقط. تجمع لقطة البيانات من Supabase وتخزنها في جداول تحت مخطط `RenderShiftTest`.

لا تحتاج الحساب السري داخل التطبيق أو GitHub. احفظه فقط كمتغير بيئة على نفس جهاز SQL Server.

مثال PowerShell:

```powershell
$env:ConnectionStrings__SqlServer="Server=localhost;Database=DatabaseName;Integrated Security=True;Encrypt=True;TrustServerCertificate=True"
$env:Sync__SupabaseServiceRoleKey="ضع_مفتاح_service_role_هنا"
dotnet run --project tools/sql-sync/RenderShift.SqlSync.csproj
```

شغّل `sql/render_shift_test_sync.sql` مرة واحدة داخل قاعدة SQL Server المطلوبة.

باستخدام SQL Server Express الخاص بك، يمكن تنفيذ التهيئة بهذا الأمر بعد تثبيت الخادم:

```powershell
$env:ConnectionStrings__SqlServer="Server=DESKTOP-ON4A0UD\SQLEXPRESS;Database=Render;Integrated Security=True;Encrypt=True;TrustServerCertificate=True"
dotnet run --project tools/sql-sync/RenderShift.SqlSync.csproj -- --init-sql
```

بعد ذلك تشغّل الأداة كخدمة Windows، وتعمل محاولة المزامنة كل 15 دقيقة الساعة 5 صباحًا. إذا انقطع الإنترنت، تعيد المحاولة تلقائيًا في أول فرصة متاحة.

لتثبيت الخدمة كنقل نهائي، استخدم PowerShell كمسؤول:

```powershell
Set-ItemProperty -Path "HKLM:\SYSTEM\CurrentControlSet\Services\RenderShiftSqlSync" -Name Environment -Value @(
  "ConnectionStrings__SqlServer=Server=localhost;Database=DatabaseName;Integrated Security=True;Encrypt=True;TrustServerCertificate=True",
  "Sync__SupabaseServiceRoleKey=ServiceRoleKey"
)
```
