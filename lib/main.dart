import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() => runApp(
  const MaterialApp(
    debugShowCheckedModeBanner: false,
    home: Directionality(textDirection: TextDirection.rtl, child: Home()),
  ),
);

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with WidgetsBindingObserver {
  static const channel = MethodChannel('wordbot');
  final level = TextEditingController();
  bool service = false;
  bool file = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    level.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) refresh();
  }

  Future<void> refresh() async {
    final s = await channel.invokeMapMethod<String, dynamic>('status');
    if (!mounted || s == null) return;
    setState(() {
      service = s['service'] as bool;
      file = s['file'] as bool;
      level.text = '${s['level']}';
    });
  }

  void message(String text) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> call(String method, [Object? args]) async {
    try {
      final r = await channel.invokeMethod<String>(method, args);
      if (r != null) message(r);
      if (method == 'pick') await refresh();
    } on PlatformException catch (e) {
      message(e.message ?? 'خطأ');
    }
  }

  Widget button(String text, VoidCallback onTap) => Padding(
    padding: const EdgeInsets.only(top: 12),
    child: FilledButton(onPressed: onTap, child: Text(text)),
  );

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('WordBot')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text('الخدمة: ${service ? "مفعلة" : "غير مفعلة"}'),
          Text('ملف المستويات: ${file ? "موجود" : "غير موجود"}'),
          button('1) تفعيل خدمة إمكانية الوصول', () => call('settings')),
          button('2) اختيار ملف JSON', () => call('pick')),
          TextField(
            controller: level,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(labelText: 'مستوى البدء'),
          ),
          button('3) حفظ وإظهار لوحة التحكم', () {
            final n = int.tryParse(level.text);
            if (n == null) {
              message('اكتب رقم المستوى');
            } else {
              call('start', n);
            }
          }),
          button('مسح كل ما تعلمه', () => call('reset')),
        ],
      ),
    );
  }
}
